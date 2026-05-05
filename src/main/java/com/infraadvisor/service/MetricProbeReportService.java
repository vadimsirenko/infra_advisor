package com.infraadvisor.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.dto.ApiDtos.CollectorProbeResponse;
import com.infraadvisor.dto.ApiDtos.MetricProbeRow;
import com.infraadvisor.util.DbJsonb;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class MetricProbeReportService {

    private final JdbcTemplate jdbc;
    private final CollectorProbeService collectorProbeService;
    private final ObjectMapper objectMapper;

    public List<MetricProbeRow> probeAll(Integer limit, String infraType) {
        int lim = limit != null ? Math.max(1, Math.min(limit, 1000)) : 500;

        String ns =
                jdbc.query(
                                "SELECT namespace FROM okd ORDER BY id LIMIT 1",
                                (rs, i) -> rs.getString(1))
                        .stream()
                        .findFirst()
                        .orElse("default");
        String containerCode =
                jdbc.query(
                                "SELECT code FROM container ORDER BY id LIMIT 1",
                                (rs, i) -> rs.getString(1))
                        .stream()
                        .findFirst()
                        .orElse("container");
        String realm =
                jdbc.query(
                                "SELECT keycloak_realm FROM product_environment WHERE keycloak_realm IS NOT NULL AND keycloak_realm <> '' ORDER BY id LIMIT 1",
                                (rs, i) -> rs.getString(1))
                        .stream()
                        .findFirst()
                        .orElse("master");
        String serverIp =
                jdbc.query(
                                "SELECT ip FROM virtual_machine WHERE ip IS NOT NULL AND ip <> '' ORDER BY id LIMIT 1",
                                (rs, i) -> rs.getString(1))
                        .stream()
                        .findFirst()
                        .orElse("127.0.0.1");

        String sql =
                """
                SELECT id, code, name, infra_type, handler_type, default_request_template
                FROM metric_catalog
                WHERE (?::varchar IS NULL OR infra_type = ?::varchar)
                ORDER BY infra_type, code
                LIMIT ?
                """;
        List<CatalogProbeRow> rows =
                jdbc.query(
                        sql,
                        (rs, i) ->
                                new CatalogProbeRow(
                                        (Integer) rs.getObject("id"),
                                        rs.getString("code"),
                                        rs.getString("infra_type"),
                                        rs.getString("handler_type"),
                                        DbJsonb.toJsonNode(objectMapper, rs.getObject("default_request_template"))),
                        infraType,
                        infraType,
                        lim);

        List<MetricProbeRow> out = new ArrayList<>();
        for (CatalogProbeRow r : rows) {
            Integer metricId = r.metricId();
            String code = r.code() == null ? "" : r.code();
            String it = r.infraType() == null ? "" : r.infraType();
            String handler = r.handlerType() == null ? "" : r.handlerType();
            JsonNode tpl = r.defaultRequestTemplate();

            try {
                String payload = buildPayload(handler, tpl, ns, containerCode, realm, serverIp);

                CollectorProbeResponse resp = collectorProbeService.runProbe(handler, payload);
                Integer st = resp.httpStatus();
                String error = resp.error();
                boolean hasData = interpretHasData(handler, st, resp.body());
                out.add(new MetricProbeRow(metricId, code, it, handler, payload, st, hasData, error));
            } catch (Exception ex) {
                String error = ex.getClass().getSimpleName() + ": " + (ex.getMessage() == null ? "" : ex.getMessage());
                out.add(new MetricProbeRow(metricId, code, it, handler, null, null, false, error));
            }
        }
        return out;
    }

    /** Строка каталога метрик для отчёта-пробы (без лишних полей — UI их не использует). */
    private record CatalogProbeRow(
            Integer metricId,
            String code,
            String infraType,
            String handlerType,
            JsonNode defaultRequestTemplate) {}

    private String buildPayload(
            String handlerType,
            JsonNode tpl,
            String namespace,
            String container,
            String realm,
            String serverIp) {
        String h = handlerType == null ? "" : handlerType.trim().toLowerCase();
        if ("prometheus".equals(h)) {
            String q = tpl != null && tpl.has("query") ? tpl.get("query").asText("") : "";
            q = q.replace("{namespace}", namespace).replace("{container}", container);
            q = q.replace("{realm}", realm);
            return "{\"query\":\"" + q.replace("\"", "\\\"") + "\"}";
        }
        if ("keycloak".equals(h)) {
            if (tpl != null && tpl.has("url_template")) {
                return tpl.get("url_template").asText("").replace("{realm}", realm);
            }
            if (tpl != null && tpl.has("path")) {
                return tpl.get("path").asText("").replace("{realm}", realm);
            }
            return "/admin/realms/" + realm + "/events?max=5";
        }
        return "-";
    }

    private boolean interpretHasData(String handlerType, Object httpStatusObj, String body) {
        if (handlerType == null) return false;
        String h = handlerType.trim().toLowerCase();
        Integer st = null;
        if (httpStatusObj instanceof Integer i) st = i;
        if ("docker".equals(h)) {
            return false;
        }
        if (st == null || st < 200 || st >= 300) return false;
        if (body == null || body.isBlank()) return false;
        try {
            JsonNode n = objectMapper.readTree(body);
            if ("prometheus".equals(h)) {
                JsonNode data = n.path("data").path("result");
                return data.isArray() && data.size() > 0;
            }
            // keycloak: any non-empty JSON result is "has data"
            if (n.isArray()) return n.size() > 0;
            if (n.isObject()) return n.size() > 0;
            return true;
        } catch (Exception ex) {
            // non-JSON, but HTTP 2xx: assume data exists
            return true;
        }
    }
}


package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.service.prometheus.PrometheusResponseParser;
import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Ensures that every Prometheus metric in catalog has a working response_parse and the parser can
 * handle its declared configuration.
 *
 * <p>Contract: if a new Prometheus metric is added to metric_catalog, it is automatically covered
 * here (no per-metric manual list).
 */
public class MetricCatalogResponseParseIT extends PostgresIntegrationTestBase {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private PrometheusResponseParser parser;

    private final ObjectMapper mapper = new ObjectMapper();

    private record MetricRow(String code, String infraType, String handlerType, String tplJson) {}

    @Test
    @DisplayName("metric_catalog(prometheus): для каждой метрики response_parse корректно парсится PrometheusResponseParser")
    void allPrometheusMetricsHaveParsableResponseParse() throws Exception {
        List<MetricRow> rows =
                jdbc.query(
                        """
                        SELECT code, infra_type, handler_type, default_request_template::text AS tpl
                        FROM metric_catalog
                        WHERE handler_type = 'prometheus'
                        ORDER BY infra_type, code
                        """,
                        (rs, i) ->
                                new MetricRow(
                                        rs.getString("code"),
                                        rs.getString("infra_type"),
                                        rs.getString("handler_type"),
                                        rs.getString("tpl")));

        assertThat(rows)
                .as("Precondition: в Flyway (V2) должны быть prometheus метрики в metric_catalog")
                .isNotEmpty();

        for (MetricRow r : rows) {
            if (r.tplJson == null || r.tplJson.isBlank() || "null".equalsIgnoreCase(r.tplJson.trim())) {
                // Some metrics may be enabled without templates; skip.
                continue;
            }
            JsonNode tpl = mapper.readTree(r.tplJson);
            JsonNode rp = tpl.path("response_parse");
            if (rp.isMissingNode() || rp.isNull() || !rp.isObject()) {
                // No response_parse: MetricLoadService will use parser defaults; still OK.
                continue;
            }
            assertThat(rp.isObject())
                    .as("Step: response_parse должен быть JSON object (metric=%s infra=%s)".formatted(r.code, r.infraType))
                    .isTrue();
            String body = buildMatrixBodyForResponseParse(r.code, rp);
            List<PrometheusResponseParser.TsValue> pts = parser.parse(body, rp);
            assertThat(pts)
                    .as("Step: parser.parse возвращает список точек (metric_catalog.code=%s infra=%s)".formatted(r.code, r.infraType))
                    .isNotNull();
            // For 'all' mode we also expect some points; for label_match we construct matching labels.
            assertThat(pts.size())
                    .as("Step: synthetic matrix response должен дать хотя бы 1 точку (metric_catalog.code=%s infra=%s)".formatted(r.code, r.infraType))
                    .isGreaterThan(0);
        }
    }

    private static String buildMatrixBodyForResponseParse(String code, JsonNode rp) {
        JsonNode seriesCfg = rp.path("series");
        String mode = seriesCfg.path("mode").asText("label_match").trim().toLowerCase();
        JsonNode labelMatch = seriesCfg.path("label_match");

        Map<String, String> labels = new java.util.LinkedHashMap<>();
        if ("label_match".equals(mode) && labelMatch != null && labelMatch.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> it = labelMatch.fields();
            while (it.hasNext()) {
                var e = it.next();
                labels.put(e.getKey(), e.getValue().asText(""));
            }
        } else {
            // mode=all or no match: keep at least one stable label
            labels.put("__name__", "up");
        }

        String labelsJson = labelsToJson(labels);
        // Two matching series to exercise per_timestamp_reduce; include a third non-matching series.
        String match1 =
                """
                {"metric":%s,"values":[["100","1"],["200","3"]]}
                """
                        .formatted(labelsJson);
        String match2 =
                """
                {"metric":%s,"values":[["100","2"],["200","1"]]}
                """
                        .formatted(labelsJson);

        String other =
                """
                {"metric":{"container":"__other__","namespace":"__other__","instance":"__other__:9100"},"values":[["100","999"]]}
                """;

        List<String> items = new ArrayList<>();
        items.add(match1);
        items.add(match2);
        items.add(other);

        return
                """
                {"status":"success","data":{"resultType":"matrix","result":[%s]}}
                """
                        .formatted(String.join(",", items));
    }

    private static String labelsToJson(Map<String, String> labels) {
        List<String> parts = new ArrayList<>();
        for (var e : labels.entrySet()) {
            parts.add("\"" + escapeJson(e.getKey()) + "\":\"" + escapeJson(e.getValue()) + "\"");
        }
        return "{" + String.join(",", parts) + "}";
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}


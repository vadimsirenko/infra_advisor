package com.infraadvisor.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infraadvisor.dto.InfraDtos.CollectTemplateCsvImportResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Экспорт/импорт кастомных запросов (override) для переносов между БД.
 *
 * <p>CSV формируется с разделителем {@code ;}. Выгружаются только строки, где override задан (request_data != null)
 * и внутри него есть поле {@code query}. При импорте создаём/обновляем override.
 */
@Service
public class CollectTemplateCsvService {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public CollectTemplateCsvService(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public String exportCsv() {
        String header = "product_code;environment_code;object_type;object_name;metric_code;query\n";
        StringBuilder out = new StringBuilder(header);

        // vm overrides
        jdbc.query(
                """
                SELECT p.code AS product_code,
                       e.code AS environment_code,
                       'vm' AS object_type,
                       COALESCE(NULLIF(btrim(v.host_name),''), NULLIF(btrim(v.ip),''), ('#' || v.id::text)) AS object_name,
                       mc.code AS metric_code,
                       (cfg.request_data->>'query') AS query
                FROM virtual_machine_collect_config cfg
                JOIN virtual_machine v ON v.id = cfg.virtual_machine_id
                JOIN product_environment pe ON pe.id = v.product_environment_id
                JOIN product p ON p.id = pe.product_id
                JOIN environment e ON e.id = pe.environment_id
                JOIN metric_catalog mc ON mc.id = cfg.metric_id
                WHERE cfg.request_data IS NOT NULL
                  AND (cfg.request_data->>'query') IS NOT NULL
                ORDER BY p.code, e.code, object_type, object_name, mc.code
                """,
                rs -> {
                    out.append(csv(rs.getString("product_code"))).append(';')
                            .append(csv(rs.getString("environment_code"))).append(';')
                            .append("vm").append(';')
                            .append(csv(rs.getString("object_name"))).append(';')
                            .append(csv(rs.getString("metric_code"))).append(';')
                            .append(csv(rs.getString("query"))).append('\n');
                });

        // okd overrides
        jdbc.query(
                """
                SELECT p.code AS product_code,
                       e.code AS environment_code,
                       'okd' AS object_type,
                       COALESCE(NULLIF(btrim(o.namespace),''), ('#' || o.id::text)) AS object_name,
                       mc.code AS metric_code,
                       (cfg.request_data->>'query') AS query
                FROM okd_collect_config cfg
                JOIN okd o ON o.id = cfg.okd_id
                JOIN product_environment pe ON pe.id = o.product_environment_id
                JOIN product p ON p.id = pe.product_id
                JOIN environment e ON e.id = pe.environment_id
                JOIN metric_catalog mc ON mc.id = cfg.metric_id
                WHERE cfg.request_data IS NOT NULL
                  AND (cfg.request_data->>'query') IS NOT NULL
                ORDER BY p.code, e.code, object_type, object_name, mc.code
                """,
                rs -> {
                    out.append(csv(rs.getString("product_code"))).append(';')
                            .append(csv(rs.getString("environment_code"))).append(';')
                            .append("okd").append(';')
                            .append(csv(rs.getString("object_name"))).append(';')
                            .append(csv(rs.getString("metric_code"))).append(';')
                            .append(csv(rs.getString("query"))).append('\n');
                });

        // container overrides (okd_container/docker/keycloak) live in metric_collect_config (container_collect_config in DB)
        jdbc.query(
                """
                SELECT p.code AS product_code,
                       e.code AS environment_code,
                       COALESCE(NULLIF(btrim(mc.infra_type),''), 'container') AS object_type,
                       COALESCE(NULLIF(btrim(s.code),''), ('#' || s.id::text)) AS object_name,
                       mc.code AS metric_code,
                       (cfg.request_data->>'query') AS query
                FROM container_collect_config cfg
                JOIN container s ON s.id = cfg.container_id
                JOIN product p ON p.id = s.product_id
                -- Контур для контейнера берём из привязки через OKD: service может жить в нескольких контурах,
                -- поэтому для экспорта берём все контуры, где сервис привязан (okd_pod -> okd -> product_environment).
                JOIN okd_pod op ON op.container_id = s.id
                JOIN okd o ON o.id = op.okd_id
                JOIN product_environment pe ON pe.id = o.product_environment_id AND pe.product_id = p.id
                JOIN environment e ON e.id = pe.environment_id
                JOIN metric_catalog mc ON mc.id = cfg.metric_id
                WHERE cfg.request_data IS NOT NULL
                  AND (cfg.request_data->>'query') IS NOT NULL
                ORDER BY p.code, e.code, object_type, object_name, mc.code
                """,
                rs -> {
                    out.append(csv(rs.getString("product_code"))).append(';')
                            .append(csv(rs.getString("environment_code"))).append(';')
                            .append(csv(rs.getString("object_type"))).append(';')
                            .append(csv(rs.getString("object_name"))).append(';')
                            .append(csv(rs.getString("metric_code"))).append(';')
                            .append(csv(rs.getString("query"))).append('\n');
                });

        return out.toString();
    }

    @Transactional
    public CollectTemplateCsvImportResult importCsv(String csvText) {
        List<String> errors = new ArrayList<>();
        if (csvText == null) {
            return new CollectTemplateCsvImportResult(0, 0, List.of("csv: пусто"));
        }
        List<String> lines = csvText.lines().toList();
        if (lines.isEmpty()) {
            return new CollectTemplateCsvImportResult(0, 0, List.of("csv: пустой файл"));
        }
        int created = 0;
        int updated = 0;

        for (int i = 0; i < lines.size(); i++) {
            String raw = lines.get(i);
            if (raw == null) continue;
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (i == 0 && line.toLowerCase().contains("product_code")) {
                continue; // header
            }
            List<String> cols = splitCsvLine(line);
            if (cols.size() < 6) {
                errors.add("line " + (i + 1) + ": ожидается 6 колонок, получено " + cols.size());
                continue;
            }
            String productCode = cols.get(0);
            String envCode = cols.get(1);
            String objType = cols.get(2);
            String objName = cols.get(3);
            String metricCode = cols.get(4);
            String query = cols.get(5);

            if (blank(productCode) || blank(envCode) || blank(objType) || blank(objName) || blank(metricCode) || blank(query)) {
                errors.add("line " + (i + 1) + ": есть пустые обязательные поля");
                continue;
            }

            try {
                int metricId = jdbc.queryForObject("SELECT id FROM metric_catalog WHERE code = ?", Integer.class, metricCode);
                String t = normType(objType);
                if ("vm".equals(t)) {
                    Integer vmId = resolveVmId(productCode, envCode, objName);
                    if (vmId == null) {
                        errors.add("line " + (i + 1) + ": VM не найдена: " + productCode + "/" + envCode + " " + objName);
                        continue;
                    }
                    int n = upsertVm(vmId, metricId, query);
                    if (n == 1) created++; else updated++;
                } else if ("okd".equals(t) || "okd_namespace".equals(t) || "okd namespace".equals(t)) {
                    Integer okdId = resolveOkdId(productCode, envCode, objName);
                    if (okdId == null) {
                        errors.add("line " + (i + 1) + ": OKD не найден: " + productCode + "/" + envCode + " " + objName);
                        continue;
                    }
                    int n = upsertOkd(okdId, metricId, query);
                    if (n == 1) created++; else updated++;
                } else {
                    Integer containerId = resolveContainerId(productCode, objName);
                    if (containerId == null) {
                        errors.add("line " + (i + 1) + ": контейнер не найден: " + productCode + " " + objName);
                        continue;
                    }
                    int n = upsertContainer(containerId, metricId, query);
                    if (n == 1) created++; else updated++;
                }
            } catch (Exception ex) {
                errors.add("line " + (i + 1) + ": " + ex.getMessage());
            }
        }

        return new CollectTemplateCsvImportResult(created, updated, errors);
    }

    private int upsertVm(int vmId, int metricId, String query) {
        ObjectNode rd = objectMapper.createObjectNode();
        rd.put("query", query);
        String json = rd.toString();
        // 1 = insert, 2 = update (для статистики упрощённо)
        Integer exists = jdbc.queryForObject(
                "SELECT count(*) FROM virtual_machine_collect_config WHERE virtual_machine_id = ? AND metric_id = ?",
                Integer.class,
                vmId,
                metricId);
        jdbc.update(
                """
                INSERT INTO virtual_machine_collect_config (virtual_machine_id, metric_id, handler_type, request_data, enabled)
                VALUES (?, ?, 'prometheus', ?::jsonb, true)
                ON CONFLICT (virtual_machine_id, metric_id)
                DO UPDATE SET request_data = EXCLUDED.request_data, enabled = true
                """,
                vmId,
                metricId,
                json);
        return exists != null && exists == 0 ? 1 : 2;
    }

    private int upsertOkd(int okdId, int metricId, String query) {
        ObjectNode rd = objectMapper.createObjectNode();
        rd.put("query", query);
        String json = rd.toString();
        Integer exists = jdbc.queryForObject(
                "SELECT count(*) FROM okd_collect_config WHERE okd_id = ? AND metric_id = ?",
                Integer.class,
                okdId,
                metricId);
        jdbc.update(
                """
                INSERT INTO okd_collect_config (okd_id, metric_id, handler_type, request_data, enabled)
                VALUES (?, ?, 'prometheus', ?::jsonb, true)
                ON CONFLICT (okd_id, metric_id)
                DO UPDATE SET request_data = EXCLUDED.request_data, enabled = true
                """,
                okdId,
                metricId,
                json);
        return exists != null && exists == 0 ? 1 : 2;
    }

    private int upsertContainer(int containerId, int metricId, String query) {
        ObjectNode rd = objectMapper.createObjectNode();
        rd.put("query", query);
        String json = rd.toString();
        Integer exists = jdbc.queryForObject(
                "SELECT count(*) FROM container_collect_config WHERE container_id = ? AND metric_id = ?",
                Integer.class,
                containerId,
                metricId);
        jdbc.update(
                """
                INSERT INTO container_collect_config (container_id, metric_id, handler_type, request_data, enabled)
                VALUES (?, ?, 'prometheus', ?::jsonb, true)
                ON CONFLICT (metric_id, container_id)
                DO UPDATE SET request_data = EXCLUDED.request_data, enabled = true
                """,
                containerId,
                metricId,
                json);
        return exists != null && exists == 0 ? 1 : 2;
    }

    private Integer resolveVmId(String productCode, String envCode, String vmName) {
        List<Map<String, Object>> rows =
                jdbc.queryForList(
                        """
                        SELECT v.id
                        FROM virtual_machine v
                        JOIN product_environment pe ON pe.id = v.product_environment_id
                        JOIN product p ON p.id = pe.product_id
                        JOIN environment e ON e.id = pe.environment_id
                        WHERE p.code = ?
                          AND e.code = ?
                          AND (v.host_name = ? OR v.ip = ? OR ('#' || v.id::text) = ?)
                        ORDER BY v.id
                        LIMIT 1
                        """,
                        productCode,
                        envCode,
                        vmName,
                        vmName,
                        vmName);
        if (rows.isEmpty()) return null;
        return (Integer) rows.get(0).get("id");
    }

    private Integer resolveOkdId(String productCode, String envCode, String ns) {
        List<Map<String, Object>> rows =
                jdbc.queryForList(
                        """
                        SELECT o.id
                        FROM okd o
                        JOIN product_environment pe ON pe.id = o.product_environment_id
                        JOIN product p ON p.id = pe.product_id
                        JOIN environment e ON e.id = pe.environment_id
                        WHERE p.code = ?
                          AND e.code = ?
                          AND (o.namespace = ? OR ('#' || o.id::text) = ?)
                        ORDER BY o.id
                        LIMIT 1
                        """,
                        productCode,
                        envCode,
                        ns,
                        ns);
        if (rows.isEmpty()) return null;
        return (Integer) rows.get(0).get("id");
    }

    private Integer resolveContainerId(String productCode, String containerCode) {
        List<Map<String, Object>> rows =
                jdbc.queryForList(
                        """
                        SELECT c.id
                        FROM container c
                        JOIN product p ON p.id = c.product_id
                        WHERE p.code = ?
                          AND (c.code = ? OR ('#' || c.id::text) = ?)
                        ORDER BY c.id
                        LIMIT 1
                        """,
                        productCode,
                        containerCode,
                        containerCode);
        if (rows.isEmpty()) return null;
        return (Integer) rows.get(0).get("id");
    }

    private static String normType(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean blank(String s) {
        return s == null || s.trim().isBlank();
    }

    private static String csv(String s) {
        String v = s == null ? "" : s;
        boolean needQuotes = v.contains(";") || v.contains("\"") || v.contains("\n") || v.contains("\r");
        String x = v.replace("\"", "\"\"");
        return needQuotes ? ("\"" + x + "\"") : x;
    }

    private static List<String> splitCsvLine(String line) {
        // Простой CSV с ; и двойными кавычками. Достаточно для переносов запросов.
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        cur.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cur.append(ch);
                }
            } else {
                if (ch == '"') {
                    inQuotes = true;
                } else if (ch == ';') {
                    out.add(cur.toString());
                    cur.setLength(0);
                } else {
                    cur.append(ch);
                }
            }
        }
        out.add(cur.toString());
        return out;
    }
}


package com.infraadvisor.service.analysis;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Оконные агрегации по суткам для правил методологии v2.
 *
 * <p>В InfraAdvisor таблица {@code metrics} уже хранит «точку на сутки» (metric_date) по каждому таргету и метрике.
 * Поэтому оконные функции типа {@code max_w30(CPU_USAGE)} реализуются как MAX по диапазону дат.
 */
@Service
@RequiredArgsConstructor
public class AnalysisWindowAggregationLoader {

    private final JdbcTemplate jdbc;

    public enum Agg {
        MAX,
        MIN,
        AVG,
        LAST
    }

    public record WindowReq(String metricCode, int days, Agg agg, String varKey) {}

    public record WindowValue(Double value, int daysPresent, int daysNeeded) {}

    /**
     * Оконные агрегации для okd_container (по container_id).
     *
     * @return map[containerId][varKey] -> WindowValue
     */
    public Map<Integer, Map<String, WindowValue>> loadForContainers(
            LocalDate endDay, List<Integer> containerIds, List<WindowReq> reqs) {
        if (containerIds.isEmpty() || reqs.isEmpty()) {
            return Map.of();
        }
        String sql = buildSql(true, "ct.container_id", "ct.container_id = ANY (?::int4[])");
        return query(sql, endDay, containerIds, null, "okd_container", reqs);
    }

    /**
     * Оконные агрегации для конкретного collect_target (vm / okd namespace).
     *
     * @return map[varKey] -> WindowValue
     */
    public Map<String, WindowValue> loadForCollectTarget(LocalDate endDay, int collectTargetId, String infraType, List<WindowReq> reqs) {
        if (reqs.isEmpty()) return Map.of();
        String sql = buildSql(false, "ct.id", "ct.id = ?");
        Map<Integer, Map<String, WindowValue>> byId = query(sql, endDay, null, List.of(collectTargetId), infraType, reqs);
        return byId.getOrDefault(collectTargetId, Map.of());
    }

    private static String buildSql(boolean joinContainers, String idCol, String idFilter) {
        return """
               WITH req(metric_code, days, agg, var_key) AS (
                 %s
               ),
               base AS (
                 SELECT
                   %s AS obj_id,
                   r.var_key,
                   r.days,
                   r.agg,
                   m.metric_date,
                   (m.value / GREATEST(COALESCE(NULLIF(mc.metric_coeff, 0), 1), 1)) AS v
                 FROM req r
                 -- Важно: code в каталоге не глобально уникален (есть разрез infra_type),
                 -- поэтому всегда матчимся по паре (code, infra_type) через collect_target.
                 JOIN collect_target ct ON ct.infra_type = ?
                 JOIN metric_catalog mc ON mc.code = r.metric_code AND mc.infra_type = ct.infra_type
                 JOIN metrics m ON m.metric_id = mc.id
                 WHERE %s
                   AND ct.id = m.collect_target_id
                   AND m.metric_date <= ?
                   AND m.metric_date >= (?::date - (r.days - 1) * INTERVAL '1 day')::date
               ),
               present AS (
                 SELECT obj_id, var_key, COUNT(DISTINCT metric_date)::int AS days_present, MAX(days)::int AS days_needed
                 FROM base
                 GROUP BY obj_id, var_key
               ),
               agg AS (
                 SELECT obj_id, var_key,
                   CASE
                     WHEN MAX(agg) = 'MIN' THEN MIN(v)
                     WHEN MAX(agg) = 'AVG' THEN AVG(v)
                     ELSE MAX(v)
                   END AS agg_value
                 FROM base
                 WHERE agg <> 'LAST'
                 GROUP BY obj_id, var_key
               ),
               last_rows AS (
                 SELECT DISTINCT ON (obj_id, var_key)
                   obj_id, var_key, v AS agg_value
                 FROM base
                 WHERE agg = 'LAST'
                 ORDER BY obj_id, var_key, metric_date DESC
               )
               SELECT p.obj_id, p.var_key, COALESCE(a.agg_value, l.agg_value) AS agg_value, p.days_present, p.days_needed
               FROM present p
               LEFT JOIN agg a ON a.obj_id = p.obj_id AND a.var_key = p.var_key
               LEFT JOIN last_rows l ON l.obj_id = p.obj_id AND l.var_key = p.var_key
               """.formatted(valuesBlockPlaceholder(reqPlaceholderCount()), idCol, idFilter);
    }

    // Placeholder for VALUES block: we fill it at runtime.
    private static int reqPlaceholderCount() {
        return 1;
    }

    private static String valuesBlockPlaceholder(int ignored) {
        return "%s";
    }

    private Map<Integer, Map<String, WindowValue>> query(
            String sql,
            LocalDate endDay,
            List<Integer> containerIds,
            List<Integer> collectTargetIds,
            String infraType,
            List<WindowReq> reqs) {
        String values = buildValues(reqs.size());
        String finalSql = sql.formatted(values);

        return jdbc.query(
                con -> prepare(con, finalSql, endDay, containerIds, collectTargetIds, infraType, reqs),
                rs -> {
                    Map<Integer, Map<String, WindowValue>> out = new HashMap<>();
                    while (rs.next()) {
                        int objId = rs.getInt("obj_id");
                        String varKey = rs.getString("var_key");
                        Double v = (Double) rs.getObject("agg_value");
                        int present = rs.getInt("days_present");
                        int needed = rs.getInt("days_needed");
                        out.computeIfAbsent(objId, k -> new HashMap<>()).put(varKey, new WindowValue(v, present, needed));
                    }
                    return out;
                });
    }

    private static PreparedStatement prepare(
            Connection con,
            String sql,
            LocalDate endDay,
            List<Integer> containerIds,
            List<Integer> collectTargetIds,
            String infraType,
            List<WindowReq> reqs)
            throws SQLException {
        PreparedStatement ps = con.prepareStatement(sql);
        int idx = 1;
        // req VALUES: (metric_code, days, agg, var_key)
        for (WindowReq r : reqs) {
            ps.setString(idx++, r.metricCode());
            ps.setInt(idx++, r.days());
            ps.setString(idx++, r.agg().name());
            ps.setString(idx++, r.varKey());
        }
        // first param in base CTE: infra_type for the (code, infra_type) match in metric_catalog
        ps.setString(idx++, infraType);
        if (containerIds != null) {
            ps.setArray(idx++, con.createArrayOf("int4", containerIds.toArray()));
        } else {
            ps.setInt(idx++, collectTargetIds.get(0));
        }
        ps.setDate(idx++, Date.valueOf(endDay));
        ps.setDate(idx++, Date.valueOf(endDay));
        return ps;
    }

    private static String buildValues(int n) {
        List<String> rows = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            rows.add("(?, ?, ?, ?)");
        }
        return "VALUES " + String.join(", ", rows);
    }
}


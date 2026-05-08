package com.infraadvisor.service.analysis;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * SQL-агрегации рядов из {@code metrics} для анализа и правил рекомендаций.
 * Вынесено из {@link com.infraadvisor.service.AnalysisService}, чтобы изолировать тяжёлые запросы от бизнес-логики формул.
 */
@Service
@RequiredArgsConstructor
public class AnalysisMetricsAggregationLoader {

    private final JdbcTemplate jdbc;

    public record AggRow(int serviceId, int metricId, String metricCode, String aggregation, Double aggValue) {}

    /**
     * Агрегаты «точечных» метрик контейнеров OKD за период. Фильтр по {@code metric_date} (как у окон правил и
     * {@link #loadAggregatedForCollectTarget}), а не по {@code ts} — иначе список рекомендаций и окна расходятся.
     */
    public List<AggRow> loadAggregated(Instant from, Instant to, List<Integer> serviceIds) {
        if (serviceIds.isEmpty()) {
            return List.of();
        }
        LocalDate fromDay = from.atZone(ZoneOffset.UTC).toLocalDate();
        LocalDate toDay = to.atZone(ZoneOffset.UTC).toLocalDate();
        String sql =
                """
                WITH enabled AS (
                    SELECT ct.container_id,
                           m.metric_id,
                           mc.code AS metric_code,
                           COALESCE(mc.aggregation, 'max') AS aggregation,
                           m.value,
                           m.metric_date,
                           GREATEST(COALESCE(NULLIF(mc.metric_coeff, 0), 1), 1) AS coeff_div
                    FROM metrics m
                    JOIN collect_target ct ON ct.id = m.collect_target_id
                    JOIN metric_catalog mc ON mc.id = m.metric_id
                    LEFT JOIN container_collect_config mcc
                           ON mcc.container_id = ct.container_id
                          AND mcc.metric_id  = m.metric_id
                    WHERE m.metric_date >= ? AND m.metric_date <= ?
                      AND ct.container_id = ANY (?::int4[])
                      AND ct.infra_type = 'okd_container'
                      AND (mcc.id IS NULL OR mcc.enabled = TRUE)
                ),
                agg AS (
                    SELECT container_id,
                           metric_id,
                           metric_code,
                           aggregation,
                           CASE aggregation
                               WHEN 'min'  THEN MIN(value / coeff_div)
                               WHEN 'avg'  THEN AVG(value / coeff_div)
                               ELSE             MAX(value / coeff_div)
                           END AS agg_value
                    FROM enabled
                    WHERE aggregation <> 'last'
                    GROUP BY container_id, metric_id, metric_code, aggregation
                ),
                last_rows AS (
                    SELECT DISTINCT ON (container_id, metric_id)
                           container_id,
                           metric_id,
                           metric_code,
                           aggregation,
                           (value / coeff_div) AS agg_value
                    FROM enabled
                    WHERE aggregation = 'last'
                    ORDER BY container_id, metric_id, metric_date DESC
                )
                SELECT container_id,
                       metric_id,
                       metric_code,
                       aggregation,
                       agg_value
                FROM agg

                UNION ALL

                SELECT container_id,
                       metric_id,
                       metric_code,
                       aggregation,
                       agg_value
                FROM last_rows
                """;

        return jdbc.query(
                con -> prepareAggStatement(con, sql, fromDay, toDay, serviceIds),
                (rs, rowNum) ->
                        new AggRow(
                                rs.getInt("container_id"),
                                rs.getInt("metric_id"),
                                rs.getString("metric_code"),
                                rs.getString("aggregation"),
                                (Double) rs.getObject("agg_value")));
    }

    public Map<String, Double> loadAggregatedForCollectTarget(
            Instant from, Instant to, int collectTargetId, String infra) {
        String cfgTable = "vm".equals(infra) ? "virtual_machine_collect_config" : "okd_collect_config";
        String cfgIdCol = "vm".equals(infra) ? "virtual_machine_id" : "okd_id";
        // В metrics есть два времени:
        // - ts: когда запись физически попала в БД (может быть "сегодня", даже если данные за февраль)
        // - metric_date: "сутки", к которым относится значение (то, что выбирает пользователь в UI)
        // Для анализов VM/OKD период задаётся по дням, поэтому фильтруем по metric_date, а не по ts.
        LocalDate fromDay = from.atZone(ZoneOffset.UTC).toLocalDate();
        LocalDate toDay = to.atZone(ZoneOffset.UTC).toLocalDate();
        String sql =
                """
                WITH enabled AS (
                    SELECT m.metric_id,
                           mc.code AS metric_code,
                           COALESCE(mc.aggregation, 'max') AS aggregation,
                           m.value,
                           m.metric_date,
                           GREATEST(COALESCE(NULLIF(mc.metric_coeff, 0), 1), 1) AS coeff_div
                    FROM metrics m
                    JOIN collect_target ct ON ct.id = m.collect_target_id
                    JOIN metric_catalog mc ON mc.id = m.metric_id
                    LEFT JOIN %s cc
                           ON cc.metric_id = m.metric_id
                          AND cc.%s = ct.%s
                    WHERE m.metric_date >= ? AND m.metric_date <= ?
                      AND ct.id = ?
                      AND ct.infra_type = ?
                      AND (cc.id IS NULL OR cc.enabled = TRUE)
                ),
                agg AS (
                    SELECT metric_code,
                           aggregation,
                           CASE aggregation
                               WHEN 'min'  THEN MIN(value / coeff_div)
                               WHEN 'avg'  THEN AVG(value / coeff_div)
                               ELSE             MAX(value / coeff_div)
                           END AS agg_value
                    FROM enabled
                    WHERE aggregation <> 'last'
                    GROUP BY metric_code, aggregation
                ),
                last_rows AS (
                    SELECT DISTINCT ON (metric_code)
                           metric_code,
                           aggregation,
                           (value / coeff_div) AS agg_value
                    FROM enabled
                    WHERE aggregation = 'last'
                    ORDER BY metric_code, metric_date DESC
                )
                SELECT metric_code, agg_value FROM agg
                UNION ALL
                SELECT metric_code, agg_value FROM last_rows
                """.formatted(cfgTable, cfgIdCol, cfgIdCol);

        List<Map.Entry<String, Double>> rows =
                jdbc.query(
                        con -> {
                            PreparedStatement ps = con.prepareStatement(sql);
                            ps.setDate(1, Date.valueOf(fromDay));
                            ps.setDate(2, Date.valueOf(toDay));
                            ps.setInt(3, collectTargetId);
                            ps.setString(4, infra);
                            return ps;
                        },
                        (rs, i) -> Map.entry(rs.getString("metric_code"), (Double) rs.getObject("agg_value")));
        Map<String, Double> out = new HashMap<>();
        for (var e : rows) {
            if (e.getKey() != null && e.getValue() != null) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    private static PreparedStatement prepareAggStatement(
            Connection con, String sql, LocalDate fromDay, LocalDate toDay, List<Integer> serviceIds)
            throws SQLException {
        PreparedStatement ps = con.prepareStatement(sql);
        ps.setDate(1, Date.valueOf(fromDay));
        ps.setDate(2, Date.valueOf(toDay));
        ps.setArray(3, con.createArrayOf("int4", serviceIds.toArray()));
        return ps;
    }
}

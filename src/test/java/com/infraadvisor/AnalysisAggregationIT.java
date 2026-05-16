package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import org.assertj.core.data.Offset;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Tests for AnalysisService aggregation logic (metric_catalog.aggregation = max/min/avg/last),
 * disabled metrics via collect_config, and missing metric behavior.
 *
 * <p>Note: production stores a single point per day (metrics PK uses metric_date), and analysis runs
 * over a date range. These tests use multiple days to validate aggregations.
 *
 * <p>Семантика «несколько точек в одном окне» (без группировки по суткам) зафиксирована в unit-тесте
 * {@link com.infraadvisor.service.AnalysisWindowAggregationSemanticsTest}.
 */
public class AnalysisAggregationIT extends PostgresIntegrationTestBase {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private TestRestTemplate rest;

    @Test
    @DisplayName("Aggregation: max/min/avg/last produce correct ctx values for one-point-per-day series")
    void aggregateUsesMetricCatalogPolicy_maxMinAvgLast() {
        int vmId = jdbc.queryForObject("SELECT id FROM virtual_machine ORDER BY id LIMIT 1", Integer.class);
        int ctId =
                jdbc.queryForObject(
                        "SELECT id FROM collect_target WHERE infra_type='vm' AND virtual_machine_id=? LIMIT 1",
                        Integer.class,
                        vmId);
        int metricId =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE infra_type='vm' AND code='VM_CPU_STEAL' LIMIT 1",
                        Integer.class);

        String originalAgg =
                jdbc.queryForObject("SELECT aggregation FROM metric_catalog WHERE id=?", String.class, metricId);

        // Ensure rule exists that exposes ctx value in formulaContext.
        int ruleId =
                jdbc.queryForObject(
                        """
                        INSERT INTO recommendation_rule(name, infra_type, result_status, formula, description, priority, enabled, methodology_code)
                        VALUES('TEST: agg VM_CPU_STEAL', 'vm', 'ok', 'VM_CPU_STEAL >= 0', 'test', 1, true, 'TEST-AGG')
                        RETURNING id
                        """,
                        Integer.class);
        linkRuleTag(jdbc, ruleId, "linux");

        LocalDate d1 = LocalDate.now().minusDays(3);
        LocalDate d2 = LocalDate.now().minusDays(2);
        LocalDate d3 = LocalDate.now().minusDays(1);
        Instant ts1 = d1.atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant ts2 = d2.atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant ts3 = d3.atStartOfDay().toInstant(ZoneOffset.UTC);

        // Control the window: remove any seed points for this metric within [d1..d3]
        jdbc.update(
                "DELETE FROM metrics WHERE collect_target_id=? AND metric_id=? AND metric_date BETWEEN ? AND ?",
                ctId,
                metricId,
                java.sql.Date.valueOf(d1),
                java.sql.Date.valueOf(d3));

        // one point per day
        upsertMetric(ctId, metricId, d1, ts1, 1.0);
        upsertMetric(ctId, metricId, d2, ts2, 10.0);
        upsertMetric(ctId, metricId, d3, ts3, 3.0);

        try {
            assertAgg("max", vmId, ruleId, d1, d3, 10.0);
            assertAgg("min", vmId, ruleId, d1, d3, 1.0);
            assertAgg("avg", vmId, ruleId, d1, d3, (1.0 + 10.0 + 3.0) / 3.0);
            assertAgg("last", vmId, ruleId, d1, d3, 3.0);
        } finally {
            jdbc.update("UPDATE metric_catalog SET aggregation=? WHERE id=?", originalAgg, metricId);
            jdbc.update("DELETE FROM recommendation_rule WHERE id=?", ruleId);
        }
    }

    @Test
    @DisplayName("Analysis ignores metric when collect_config.enabled=false (metric absent in ctx => rule not fired)")
    void analyzeIgnoresDisabledMetricViaCollectConfig() {
        int vmId = jdbc.queryForObject("SELECT id FROM virtual_machine ORDER BY id LIMIT 1", Integer.class);
        int ctId =
                jdbc.queryForObject(
                        "SELECT id FROM collect_target WHERE infra_type='vm' AND virtual_machine_id=? LIMIT 1",
                        Integer.class,
                        vmId);
        int metricId =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE infra_type='vm' AND code='VM_CPU_STEAL' LIMIT 1",
                        Integer.class);

        int ruleId =
                jdbc.queryForObject(
                        """
                        INSERT INTO recommendation_rule(name, infra_type, result_status, formula, description, priority, enabled, methodology_code)
                        VALUES('TEST: disabled metric', 'vm', 'ok', 'VM_CPU_STEAL >= 0', 'test', 1, true, 'TEST-DIS')
                        RETURNING id
                        """,
                        Integer.class);
        linkRuleTag(jdbc, ruleId, "linux");

        LocalDate d = LocalDate.now().minusDays(1);
        upsertMetric(ctId, metricId, d, d.atStartOfDay().toInstant(ZoneOffset.UTC), 1.0);

        // Disable metric via vm collect config.
        jdbc.update(
                """
                INSERT INTO virtual_machine_collect_config (virtual_machine_id, metric_id, handler_type, request_data, interval_sec, enabled)
                VALUES (?, ?, 'prometheus', NULL, NULL, FALSE)
                ON CONFLICT ON CONSTRAINT vm_collect_config_vm_metric_key
                DO UPDATE SET enabled = FALSE
                """,
                vmId,
                metricId);

        try {
            Map<?, ?> res = analyzeVmResource(vmId, LocalDate.now().minusDays(7), LocalDate.now());
            List<?> recs = (List<?>) res.get("recommendations");
            boolean fired =
                    recs != null
                            && recs.stream()
                                    .filter(Map.class::isInstance)
                                    .map(Map.class::cast)
                                    .anyMatch(m -> ruleId == Integer.parseInt(String.valueOf(m.get("rule_id"))));
            assertThat(fired).isFalse();
        } finally {
            jdbc.update(
                    "UPDATE virtual_machine_collect_config SET enabled = TRUE WHERE virtual_machine_id=? AND metric_id=?",
                    vmId,
                    metricId);
            jdbc.update("DELETE FROM recommendation_rule WHERE id=?", ruleId);
        }
    }

    @Test
    @DisplayName("Missing metric => rule doesn't fire (Metric not available)")
    void analyzeTreatsMissingMetricAsNotAvailable() {
        int vmId = jdbc.queryForObject("SELECT id FROM virtual_machine ORDER BY id LIMIT 1", Integer.class);
        int ctId =
                jdbc.queryForObject(
                        "SELECT id FROM collect_target WHERE infra_type='vm' AND virtual_machine_id=? LIMIT 1",
                        Integer.class,
                        vmId);
        int metricId =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE infra_type='vm' AND code='VM_CPU_STEAL' LIMIT 1",
                        Integer.class);

        int ruleId =
                jdbc.queryForObject(
                        """
                        INSERT INTO recommendation_rule(name, infra_type, result_status, formula, description, priority, enabled, methodology_code)
                        VALUES('TEST: missing metric', 'vm', 'ok', 'VM_CPU_STEAL >= 0', 'test', 1, true, 'TEST-MIS')
                        RETURNING id
                        """,
                        Integer.class);
        linkRuleTag(jdbc, ruleId, "linux");

        jdbc.update("DELETE FROM metrics WHERE collect_target_id=? AND metric_id=?", ctId, metricId);

        try {
            Map<?, ?> res = analyzeVmResource(vmId, LocalDate.now().minusDays(7), LocalDate.now());
            List<?> recs = (List<?>) res.get("recommendations");
            boolean fired =
                    recs != null
                            && recs.stream()
                                    .filter(Map.class::isInstance)
                                    .map(Map.class::cast)
                                    .anyMatch(m -> ruleId == Integer.parseInt(String.valueOf(m.get("rule_id"))));
            assertThat(fired).isFalse();
        } finally {
            jdbc.update("DELETE FROM recommendation_rule WHERE id=?", ruleId);
        }
    }

    @Test
    @DisplayName("/analyze-resource: контекст формул делит агрегат на metric_coeff из каталога")
    void analyzeResourceAppliesMetricCoeffFromCatalog() {
        int vmId = jdbc.queryForObject("SELECT id FROM virtual_machine ORDER BY id LIMIT 1", Integer.class);
        int ctId =
                jdbc.queryForObject(
                        "SELECT id FROM collect_target WHERE infra_type='vm' AND virtual_machine_id=? LIMIT 1",
                        Integer.class,
                        vmId);
        int metricId =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE infra_type='vm' AND code='VM_CPU_STEAL' LIMIT 1",
                        Integer.class);
        int origCoeff =
                jdbc.queryForObject("SELECT metric_coeff FROM metric_catalog WHERE id = ?", Integer.class, metricId);

        int ruleId =
                jdbc.queryForObject(
                        """
                        INSERT INTO recommendation_rule(name, infra_type, result_status, formula, description, priority, enabled, methodology_code)
                        VALUES('TEST: metric coeff', 'vm', 'ok', 'VM_CPU_STEAL >= 1', 'test', 1, true, 'TEST-COEF')
                        RETURNING id
                        """,
                        Integer.class);
        linkRuleTag(jdbc, ruleId, "linux");

        LocalDate d1 = LocalDate.now().minusDays(2);
        Instant ts1 = d1.atStartOfDay().toInstant(ZoneOffset.UTC);

        jdbc.update(
                "DELETE FROM metrics WHERE collect_target_id=? AND metric_id=? AND metric_date BETWEEN ? AND ?",
                ctId,
                metricId,
                java.sql.Date.valueOf(d1),
                java.sql.Date.valueOf(d1));

        jdbc.update("UPDATE metric_catalog SET metric_coeff = 10 WHERE id = ?", metricId);
        upsertMetric(ctId, metricId, d1, ts1, 45.0);

        try {
            Map<?, ?> res = analyzeVmResource(vmId, d1, d1);
            List<?> recs = (List<?>) res.get("recommendations");
            assertThat(recs).isNotNull();
            Map<?, ?> hit =
                    (Map<?, ?>)
                            recs.stream()
                                    .filter(Map.class::isInstance)
                                    .map(Map.class::cast)
                                    .filter(m -> ruleId == Integer.parseInt(String.valueOf(m.get("rule_id"))))
                                    .findFirst()
                                    .orElse(null);
            assertThat(hit).as("правило с порогом 1 должно сработать на 45/10").isNotNull();
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> ctxList = (List<Map<String, Object>>) hit.get("formula_context");
            Map<String, Object> entry =
                    ctxList.stream()
                            .filter(m -> "VM_CPU_STEAL".equals(String.valueOf(m.get("key"))))
                            .findFirst()
                            .orElse(null);
            assertThat(entry).isNotNull();
            double v = Double.parseDouble(String.valueOf(entry.get("value")));
            assertThat(v).isCloseTo(4.5, Offset.offset(1e-6));
        } finally {
            jdbc.update("UPDATE metric_catalog SET metric_coeff=? WHERE id=?", origCoeff, metricId);
            jdbc.update("DELETE FROM recommendation_rule WHERE id=?", ruleId);
            jdbc.update(
                    "DELETE FROM metrics WHERE collect_target_id=? AND metric_id=? AND metric_date = ?",
                    ctId,
                    metricId,
                    java.sql.Date.valueOf(d1));
        }
    }

    private void assertAgg(String agg, int vmId, int ruleId, LocalDate from, LocalDate to, double expected) {
        Integer metricId =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE infra_type='vm' AND code='VM_CPU_STEAL' LIMIT 1",
                        Integer.class);
        jdbc.update("UPDATE metric_catalog SET aggregation=? WHERE id=?", agg, metricId);

        Map<?, ?> res = analyzeVmResource(vmId, from, to);
        List<?> recs = (List<?>) res.get("recommendations");
        assertThat(recs).isNotNull();
        Map<?, ?> hit =
                (Map<?, ?>)
                        recs.stream()
                                .filter(Map.class::isInstance)
                                .map(Map.class::cast)
                                .filter(m -> ruleId == Integer.parseInt(String.valueOf(m.get("rule_id"))))
                                .findFirst()
                                .orElse(null);
        assertThat(hit).as("rule should fire to expose formula_context").isNotNull();
        assertThat(hit.get("formula_context")).isInstanceOf(List.class);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> ctxList = (List<Map<String, Object>>) hit.get("formula_context");
        Map<String, Object> vmSteal =
                ctxList.stream()
                        .filter(m -> "VM_CPU_STEAL".equals(String.valueOf(m.get("key"))))
                        .findFirst()
                        .orElse(null);
        assertThat(vmSteal).isNotNull();
        double v = Double.parseDouble(String.valueOf(vmSteal.get("value")));
        assertThat(v).isCloseTo(expected, org.assertj.core.data.Offset.offset(1e-6));
    }

    private Map<?, ?> analyzeVmResource(int vmId, LocalDate from, LocalDate to) {
        Map<String, Object> body =
                Map.of(
                        "infra_type",
                        "vm",
                        "virtual_machine_id",
                        vmId,
                        "from_ts",
                        from + "T00:00:00Z",
                        "to_ts",
                        to + "T23:59:59Z");
        ResponseEntity<Map> resp = rest.postForEntity("/analyze-resource", body, Map.class);
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();
        return resp.getBody();
    }

    private void upsertMetric(int ctId, int metricId, LocalDate d, Instant ts, double value) {
        jdbc.update(
                """
                INSERT INTO metrics(metric_date, ts, collect_target_id, metric_id, value)
                VALUES(?, ?, ?, ?, ?)
                ON CONFLICT (metric_date, collect_target_id, metric_id)
                DO UPDATE SET value = EXCLUDED.value, ts = EXCLUDED.ts
                """,
                java.sql.Date.valueOf(d),
                java.sql.Timestamp.from(ts),
                ctId,
                metricId,
                value);
    }
}


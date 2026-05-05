package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Coverage tests for ALL enabled recommendation rules.
 *
 * <p>Contract: if a new rule is added/enabled in DB seed, this test must fail until scenarios are
 * added here (so we always test every rule, including boundaries).
 */
public class RecommendationRulesIT extends PostgresIntegrationTestBase {

    @Autowired private TestRestTemplate rest;
    @Autowired private JdbcTemplate jdbc;

    private record RuleRow(int id, String name, String infraType, String formula) {}

    private record Scenario(String name, String infraType, Map<String, Double> vars, boolean shouldFire) {}

    @Test
    @DisplayName("Все enabled recommendation_rule покрыты сценариями и проверены на границах (>, >=, guards)")
    void allEnabledRulesAreCoveredAndBehaveOnBoundaries() {
        List<RuleRow> rules =
                jdbc.query(
                        """
                        SELECT id, name, infra_type, formula
                        FROM recommendation_rule
                        WHERE enabled = true AND formula IS NOT NULL AND formula <> ''
                        ORDER BY infra_type, priority, id
                        """,
                        (rs, i) ->
                                new RuleRow(
                                        rs.getInt("id"),
                                        rs.getString("name"),
                                        rs.getString("infra_type"),
                                        rs.getString("formula")));

        // Scenarios define complete expected coverage for all enabled rules.
        Map<String, List<Scenario>> byRuleFormula = new HashMap<>();

        byRuleFormula.put(
                "CPU_LIMITS > 0 and CPU_USAGE / CPU_LIMITS > 0.85",
                List.of(
                        new Scenario(
                                "fires above 0.85",
                                "okd_container",
                                Map.of("CPU_LIMITS", 1.0, "CPU_USAGE", 0.851),
                                true),
                        new Scenario(
                                "does not fire at 0.85 boundary",
                                "okd_container",
                                Map.of("CPU_LIMITS", 1.0, "CPU_USAGE", 0.85),
                                false),
                        new Scenario(
                                "does not fire when limit is 0 (guard)",
                                "okd_container",
                                Map.of("CPU_LIMITS", 0.0, "CPU_USAGE", 1.0),
                                false)));

        byRuleFormula.put(
                "RAM_LIMITS > 0 and RAM_USAGE / RAM_LIMITS > 0.85",
                List.of(
                        new Scenario(
                                "fires above 0.85",
                                "okd_container",
                                Map.of("RAM_LIMITS", 100.0, "RAM_USAGE", 86.0),
                                true),
                        new Scenario(
                                "does not fire at 0.85 boundary",
                                "okd_container",
                                Map.of("RAM_LIMITS", 100.0, "RAM_USAGE", 85.0),
                                false),
                        new Scenario(
                                "does not fire when limit is 0 (guard)",
                                "okd_container",
                                Map.of("RAM_LIMITS", 0.0, "RAM_USAGE", 1.0),
                                false)));

        byRuleFormula.put(
                "CPU_LIMITS > 0 and RAM_LIMITS > 0 and CPU_USAGE / CPU_LIMITS < 0.20 and RAM_USAGE / RAM_LIMITS < 0.20",
                List.of(
                        new Scenario(
                                "fires below 0.20/0.20",
                                "okd_container",
                                Map.of(
                                        "CPU_LIMITS",
                                        10.0,
                                        "CPU_USAGE",
                                        1.99,
                                        "RAM_LIMITS",
                                        100.0,
                                        "RAM_USAGE",
                                        19.99),
                                true),
                        new Scenario(
                                "does not fire at CPU boundary 0.20",
                                "okd_container",
                                Map.of(
                                        "CPU_LIMITS",
                                        10.0,
                                        "CPU_USAGE",
                                        2.0,
                                        "RAM_LIMITS",
                                        100.0,
                                        "RAM_USAGE",
                                        19.0),
                                false),
                        new Scenario(
                                "does not fire when limits are 0 (guard)",
                                "okd_container",
                                Map.of("CPU_LIMITS", 0.0, "CPU_USAGE", 0.0, "RAM_LIMITS", 0.0, "RAM_USAGE", 0.0),
                                false)));

        byRuleFormula.put(
                "CPU_THROTTLE > 0.1",
                List.of(
                        new Scenario(
                                "fires above 0.1",
                                "okd_container",
                                Map.of("CPU_THROTTLE", 0.1001),
                                true),
                        new Scenario(
                                "does not fire at 0.1 boundary",
                                "okd_container",
                                Map.of("CPU_THROTTLE", 0.1),
                                false)));

        byRuleFormula.put(
                "RESTARTS > 0.5",
                List.of(
                        new Scenario(
                                "fires above 0.5",
                                "okd_container",
                                Map.of("RESTARTS", 0.5001),
                                true),
                        new Scenario(
                                "does not fire at 0.5 boundary",
                                "okd_container",
                                Map.of("RESTARTS", 0.5),
                                false)));

        byRuleFormula.put(
                "VM_MEM_TOTAL > 0 and VM_MEM_AVAIL / VM_MEM_TOTAL < 0.10",
                List.of(
                        new Scenario(
                                "fires below 0.10",
                                "vm",
                                Map.of("VM_MEM_TOTAL", 100.0, "VM_MEM_AVAIL", 9.99),
                                true),
                        new Scenario(
                                "does not fire at 0.10 boundary",
                                "vm",
                                Map.of("VM_MEM_TOTAL", 100.0, "VM_MEM_AVAIL", 10.0),
                                false),
                        new Scenario(
                                "does not fire when total is 0 (guard)",
                                "vm",
                                Map.of("VM_MEM_TOTAL", 0.0, "VM_MEM_AVAIL", 0.0),
                                false)));

        byRuleFormula.put(
                "VM_SWAP_OUT > 0",
                List.of(
                        new Scenario(
                                "fires above 0",
                                "vm",
                                Map.of("VM_SWAP_OUT", 0.0001),
                                true),
                        new Scenario(
                                "does not fire at 0 boundary",
                                "vm",
                                Map.of("VM_SWAP_OUT", 0.0),
                                false)));

        byRuleFormula.put(
                "VM_CPU_STEAL > 0.01",
                List.of(
                        new Scenario(
                                "fires above 0.01",
                                "vm",
                                Map.of("VM_CPU_STEAL", 0.0100001),
                                true),
                        new Scenario(
                                "does not fire at 0.01 boundary",
                                "vm",
                                Map.of("VM_CPU_STEAL", 0.01),
                                false)));

        Set<String> expectedRuleFormulas = byRuleFormula.keySet();
        Set<String> actualRuleFormulas =
                rules.stream().map(RuleRow::formula).collect(java.util.stream.Collectors.toSet());
        assertThat(actualRuleFormulas)
                .as("Step: набор enabled правил из БД должен совпадать с набором сценариев в тесте (иначе добавьте сценарии)")
                .isEqualTo(expectedRuleFormulas);

        int containerId = jdbc.queryForObject("SELECT id FROM container ORDER BY id LIMIT 1", Integer.class);
        int vmId = jdbc.queryForObject("SELECT id FROM virtual_machine ORDER BY id LIMIT 1", Integer.class);
        assertThat(containerId).as("Precondition: в fill_data_tests.sql есть хотя бы один container").isNotNull();
        assertThat(vmId).as("Precondition: в fill_data_tests.sql есть хотя бы одна virtual_machine").isNotNull();

        LocalDate to = LocalDate.now();
        LocalDate from = to.minusDays(2);

        for (RuleRow r : rules) {
            List<Scenario> scenarios = byRuleFormula.get(r.formula());
            assertThat(scenarios)
                    .as("Step: для каждого enabled правила есть список сценариев (rule=%s)".formatted(r.formula()))
                    .isNotNull();
            for (Scenario s : scenarios) {
                assertThat(s.infraType)
                        .as("Step: сценарий и правило должны совпадать по infra_type (rule=%s scenario=%s)".formatted(r.name(), s.name()))
                        .isEqualTo(r.infraType());

                if ("okd_container".equals(r.infraType())) {
                    int ctId =
                            jdbc.queryForObject(
                                    "SELECT id FROM collect_target WHERE infra_type='okd_container' AND container_id = ? ORDER BY id LIMIT 1",
                                    Integer.class,
                                    containerId);
                    assertThat(ctId)
                            .as("Precondition: есть collect_target okd_container для container_id=%s".formatted(containerId))
                            .isNotNull();
                    applyMetrics(ctId, r.infraType(), s.vars, from, to);
                    boolean fired = analyzeContainerHasRule(containerId, from, to, r.id());
                    assertThat(fired)
                            .as("Step: правило должно %s (rule=%s scenario=%s formula=%s vars=%s)"
                                    .formatted(
                                            s.shouldFire ? "сработать" : "НЕ сработать",
                                            r.name(),
                                            s.name(),
                                            r.formula(),
                                            s.vars()))
                            .isEqualTo(s.shouldFire);
                } else if ("vm".equals(r.infraType())) {
                    int ctId =
                            jdbc.queryForObject(
                                    "SELECT id FROM collect_target WHERE infra_type='vm' AND virtual_machine_id = ? ORDER BY id LIMIT 1",
                                    Integer.class,
                                    vmId);
                    assertThat(ctId)
                            .as("Precondition: есть collect_target vm для virtual_machine_id=%s".formatted(vmId))
                            .isNotNull();
                    applyMetrics(ctId, r.infraType(), s.vars, from, to);
                    boolean fired = analyzeVmHasRule(vmId, from, to, r.id());
                    assertThat(fired)
                            .as("Step: правило должно %s (rule=%s scenario=%s formula=%s vars=%s)"
                                    .formatted(
                                            s.shouldFire ? "сработать" : "НЕ сработать",
                                            r.name(),
                                            s.name(),
                                            r.formula(),
                                            s.vars()))
                            .isEqualTo(s.shouldFire);
                } else {
                    throw new IllegalStateException("Unexpected infra_type in enabled rules: " + r.infraType());
                }
            }
        }
    }

    private void applyMetrics(
            int collectTargetId, String infraType, Map<String, Double> vars, LocalDate from, LocalDate to) {
        // Clear previous points for involved metrics in the date window
        for (String code : vars.keySet()) {
            Integer metricId =
                    jdbc.queryForObject(
                            "SELECT id FROM metric_catalog WHERE code = ? AND infra_type = ? LIMIT 1",
                            Integer.class,
                            code,
                            infraType);
            assertThat(metricId)
                    .as("Precondition: metric_catalog содержит метрику code=%s infra_type=%s".formatted(code, infraType))
                    .isNotNull();
            jdbc.update(
                    "DELETE FROM metrics WHERE collect_target_id = ? AND metric_id = ? AND metric_date >= ? AND metric_date <= ?",
                    collectTargetId,
                    metricId,
                    from,
                    to);
        }
        // Insert one point per day to exercise date filtering + aggregation
        for (Map.Entry<String, Double> e : vars.entrySet()) {
            String code = e.getKey();
            Double v = e.getValue();
            Integer metricId =
                    jdbc.queryForObject(
                            "SELECT id FROM metric_catalog WHERE code = ? AND infra_type = ? LIMIT 1",
                            Integer.class,
                            code,
                            infraType);
            assertThat(metricId)
                    .as("Precondition: metric_catalog содержит метрику code=%s infra_type=%s".formatted(code, infraType))
                    .isNotNull();
            for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
                jdbc.update(
                        """
                        INSERT INTO metrics(metric_date, ts, collect_target_id, metric_id, value)
                        VALUES(?, ?, ?, ?, ?)
                        ON CONFLICT (metric_date, collect_target_id, metric_id)
                        DO UPDATE SET value = EXCLUDED.value, ts = EXCLUDED.ts
                        """,
                        d,
                        java.sql.Timestamp.from(d.atStartOfDay(java.time.ZoneOffset.UTC).toInstant()),
                        collectTargetId,
                        metricId,
                        v);
            }
        }
    }

    private boolean analyzeContainerHasRule(int serviceId, LocalDate from, LocalDate to, int ruleId) {
        Map<String, Object> body =
                Map.of(
                        "service_id",
                        serviceId,
                        "from_ts",
                        from + "T00:00:00",
                        "to_ts",
                        to + "T23:59:59");
        ResponseEntity<List> resp = rest.postForEntity("/analyze", body, List.class);
        assertThat(resp.getStatusCode().is2xxSuccessful())
                .as("Step: POST /analyze (service_id=%s) возвращает 2xx".formatted(serviceId))
                .isTrue();
        List<?> rows = resp.getBody();
        assertThat(rows).as("Step: /analyze возвращает массив результатов").isNotNull();
        assertThat(rows.size()).as("Step: /analyze по service_id возвращает ровно 1 запись").isEqualTo(1);
        Map<?, ?> first = (Map<?, ?>) rows.get(0);
        List<?> recs = (List<?>) first.get("recommendations");
        if (recs == null) return false;
        return recs.stream()
                .filter(Map.class::isInstance)
                .map(Map.class::cast)
                .anyMatch(m -> ruleId == Integer.parseInt(String.valueOf(m.get("rule_id"))));
    }

    private boolean analyzeVmHasRule(int vmId, LocalDate from, LocalDate to, int ruleId) {
        Map<String, Object> body =
                Map.of(
                        "infra_type",
                        "vm",
                        "virtual_machine_id",
                        vmId,
                        "from_ts",
                        from + "T00:00:00",
                        "to_ts",
                        to + "T23:59:59");
        ResponseEntity<Map> resp = rest.postForEntity("/analyze-resource", body, Map.class);
        assertThat(resp.getStatusCode().is2xxSuccessful())
                .as("Step: POST /analyze-resource (vmId=%s) возвращает 2xx".formatted(vmId))
                .isTrue();
        Map<?, ?> row = resp.getBody();
        assertThat(row).as("Step: /analyze-resource возвращает объект результата").isNotNull();
        List<?> recs = (List<?>) row.get("recommendations");
        if (recs == null) return false;
        return recs.stream()
                .filter(Map.class::isInstance)
                .map(Map.class::cast)
                .anyMatch(m -> ruleId == Integer.parseInt(String.valueOf(m.get("rule_id"))));
    }
}


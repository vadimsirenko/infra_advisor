package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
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
 * Проверка изоляции оконных агрегаций по infra_type.
 *
 * <p>В metric_catalog code не обязан быть глобально уникальным: один и тот же code может существовать
 * для разных infra_type. Оконные агрегации должны выбирать метрику по паре (code, infra_type),
 * иначе в контекст формулы попадёт "чужая" метрика.
 */
public class WindowAggInfraTypeIsolationIT extends PostgresIntegrationTestBase {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private TestRestTemplate rest;

    @Test
    @DisplayName("window agg matches metric_catalog by (code, infra_type), not only by code")
    void windowAggDoesNotMixSameCodeAcrossInfraTypes() {
        int vmId = jdbc.queryForObject("SELECT id FROM virtual_machine ORDER BY id LIMIT 1", Integer.class);
        int vmCtId =
                jdbc.queryForObject(
                        "SELECT id FROM collect_target WHERE infra_type='vm' AND virtual_machine_id=? LIMIT 1",
                        Integer.class,
                        vmId);

        Integer okdCtId =
                jdbc.queryForObject("SELECT id FROM collect_target WHERE infra_type='okd' ORDER BY id LIMIT 1", Integer.class);
        assertThat(okdCtId).as("В тестовой БД должен быть хотя бы один collect_target для okd").isNotNull();

        String code = "TEST_DUP_CODE";

        Integer vmMetricId =
                jdbc.queryForObject(
                        """
                        INSERT INTO metric_catalog(code, name, description, unit, infra_type, aggregation, handler_type, metric_coeff)
                        VALUES (?, 't', 't', 'count', 'vm', 'max', 'prometheus', 1)
                        RETURNING id
                        """,
                        Integer.class,
                        code);
        Integer okdMetricId =
                jdbc.queryForObject(
                        """
                        INSERT INTO metric_catalog(code, name, description, unit, infra_type, aggregation, handler_type, metric_coeff)
                        VALUES (?, 't', 't', 'count', 'okd', 'max', 'prometheus', 1)
                        RETURNING id
                        """,
                        Integer.class,
                        code);

        Integer ruleId =
                jdbc.queryForObject(
                        """
                        INSERT INTO recommendation_rule(name, infra_type, result_status, formula, description, priority, enabled, methodology_code)
                        VALUES('TEST: window infra isolation', 'vm', 'reduce_cpu', 'max_w7(%s) > 100', 't', 1, true, 'TEST-WINFRA')
                        RETURNING id
                        """.formatted(code),
                        Integer.class);

        LocalDate d = LocalDate.now().minusDays(1);
        Instant ts = d.atStartOfDay().toInstant(ZoneOffset.UTC);

        try {
            // clean any previous leftovers for this day
            jdbc.update(
                    "DELETE FROM metrics WHERE metric_date=? AND collect_target_id IN (?, ?) AND metric_id IN (?, ?)",
                    java.sql.Date.valueOf(d),
                    vmCtId,
                    okdCtId,
                    vmMetricId,
                    okdMetricId);

            // vm gets low value -> rule should NOT fire if vm metric is used
            upsertMetric(vmCtId, vmMetricId, d, ts, 1.0);
            // okd gets high value -> if bug mixes by code only, vm rule might fire incorrectly
            upsertMetric(okdCtId, okdMetricId, d, ts, 1000.0);

            Map<?, ?> res = analyzeVmResource(vmId, LocalDate.now().minusDays(7), LocalDate.now());
            List<?> recs = (List<?>) res.get("recommendations");
            boolean fired =
                    recs != null
                            && recs.stream()
                                    .filter(Map.class::isInstance)
                                    .map(Map.class::cast)
                                    .anyMatch(m -> ruleId == Integer.parseInt(String.valueOf(m.get("rule_id"))));
            assertThat(fired).as("правило vm не должно брать значение okd с тем же code").isFalse();
        } finally {
            jdbc.update("DELETE FROM recommendation_rule WHERE id=?", ruleId);
            jdbc.update("DELETE FROM metric_catalog WHERE id IN (?, ?)", vmMetricId, okdMetricId);
            jdbc.update(
                    "DELETE FROM metrics WHERE collect_target_id IN (?, ?) AND metric_date = ?",
                    vmCtId,
                    okdCtId,
                    java.sql.Date.valueOf(d));
        }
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


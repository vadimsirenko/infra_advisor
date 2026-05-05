package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Проверка правил OKD namespace (квоты ResourceQuota) по методологии:
 * при used/hard > порога /analyze-resource должен вернуть рекомендацию.
 */
public class OkdNamespaceQuotaRulesIT extends PostgresIntegrationTestBase {

    @Autowired private TestRestTemplate rest;
    @Autowired private JdbcTemplate jdbc;

    @Test
    @DisplayName("OKD namespace quota: used/hard > 0.85 даёт рекомендацию")
    void okdQuotaNearHard_firesRecommendation() {
        Integer ctOkdId =
                jdbc.queryForObject(
                        "SELECT id FROM collect_target WHERE infra_type='okd' ORDER BY id LIMIT 1",
                        Integer.class);
        Integer okdId =
                jdbc.queryForObject(
                        "SELECT okd_id FROM collect_target WHERE id = ?",
                        Integer.class,
                        ctOkdId);
        assertThat(ctOkdId).isNotNull();
        assertThat(okdId).isNotNull();

        int cpuUsed =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE infra_type='okd' AND code='NS_QUOTA_CPU_USED' LIMIT 1",
                        Integer.class);
        int cpuHard =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE infra_type='okd' AND code='NS_QUOTA_CPU_HARD' LIMIT 1",
                        Integer.class);

        LocalDate d = LocalDate.now().minusDays(1);
        Instant ts = d.atStartOfDay().plusHours(12).toInstant(java.time.ZoneOffset.UTC);

        upsertMetric(ctOkdId, cpuHard, d, ts, 100.0);
        upsertMetric(ctOkdId, cpuUsed, d, ts, 90.0); // 0.9 > 0.85

        Map<String, Object> body =
                Map.of(
                        "infra_type", "okd",
                        "okd_id", okdId,
                        "from_ts", d + "T00:00:00Z",
                        "to_ts", d + "T23:59:59Z");

        ResponseEntity<Map> resp = rest.postForEntity("/analyze-resource", body, Map.class);
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();
        Map<?, ?> r = resp.getBody();
        assertThat(r).isNotNull();
        assertThat(r.get("has_issues")).as("должно быть хотя бы одно правило").isEqualTo(Boolean.TRUE);
        Object recsObj = r.get("recommendations");
        assertThat(recsObj).isInstanceOfAny(List.class);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> recs = (List<Map<String, Object>>) recsObj;
        assertThat(recs)
                .as("должна быть рекомендация по квоте CPU")
                .anySatisfy(x -> assertThat(String.valueOf(x.get("result_status"))).isEqualTo("add_cpu"));
    }

    private void upsertMetric(int collectTargetId, int metricId, LocalDate metricDate, Instant ts, double value) {
        jdbc.update(
                """
                INSERT INTO metrics (metric_date, ts, collect_target_id, metric_id, value)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (metric_date, collect_target_id, metric_id)
                DO UPDATE SET ts = EXCLUDED.ts, value = EXCLUDED.value
                """,
                metricDate,
                java.sql.Timestamp.from(ts),
                collectTargetId,
                metricId,
                value);
    }
}


package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

public class AnalyzeEndpointIT extends PostgresIntegrationTestBase {

    @Autowired private TestRestTemplate rest;
    @Autowired private JdbcTemplate jdbc;

    @Test
    @DisplayName("API /analyze: возвращает okd_container результаты с рекомендациями")
    void analyzeReturnsRecommendationsForOkdContainer() {
        // Seed for tests is generated for the last 30 days (see fill_data_tests.sql в classpath)
        LocalDate to = LocalDate.now();
        LocalDate from = to.minusDays(29);

        Integer productId = jdbc.queryForObject("SELECT id FROM product WHERE code='SNP' LIMIT 1", Integer.class);
        Integer envId = jdbc.queryForObject("SELECT id FROM environment WHERE code='dev' LIMIT 1", Integer.class);
        assertThat(productId).as("Precondition: в fill_data_tests.sql есть product SNP").isNotNull();
        assertThat(envId).as("Precondition: в Flyway (V2) есть environment dev").isNotNull();

        Map<String, Object> body =
                Map.of(
                        "from_ts", from + "T00:00:00Z",
                        "to_ts", to + "T23:59:59Z",
                        "product_id", productId,
                        "environment_id", envId,
                        "infra_type", "okd_container");

        ResponseEntity<List> resp = rest.postForEntity("/analyze", body, List.class);
        assertThat(resp.getStatusCode().is2xxSuccessful())
                .as("Step: POST /analyze должен вернуть 2xx")
                .isTrue();

        List<?> rows = resp.getBody();
        assertThat(rows).as("Step: тело ответа должно быть массивом результатов").isNotNull();
        assertThat(rows.size()).as("Step: должны быть результаты в seed").isGreaterThan(0);

        Map<?, ?> first = (Map<?, ?>) rows.get(0);
        assertThat(first.get("infra_type"))
                .as("Step: infra_type результата должен быть okd_container (инференс по связям OKD)")
                .isEqualTo("okd_container");
        assertThat(first.containsKey("service_id")).as("Step: результат содержит service_id").isTrue();
        assertThat(first.containsKey("service_code")).as("Step: результат содержит service_code").isTrue();
        assertThat(first.containsKey("recommendations")).as("Step: результат содержит recommendations").isTrue();

        // Узкий assert по сиду fill_data_tests.sql: контейнер bff — «hot», CPU_USAGE/CPU_LIMITS > 0.85
        Map<?, ?> bffRow =
                rows.stream()
                        .filter(Map.class::isInstance)
                        .map(r -> (Map<?, ?>) r)
                        .filter(m -> "bff".equals(Objects.toString(m.get("service_code"), null)))
                        .findFirst()
                        .orElseThrow(() -> new AssertionError("В fill_data_tests для SNP/dev должен быть контейнер bff"));
        List<?> bffRecs = (List<?>) bffRow.get("recommendations");
        assertThat(bffRecs)
                .as("Step: у bff из сидов должны сработать правила (не пустой список)")
                .isNotNull()
                .isNotEmpty();

        String highCpuRuleName = "OKD: высокая утилизация CPU / лимит";
        assertThat(
                        bffRecs.stream()
                                .filter(Map.class::isInstance)
                                .map(m -> (Map<?, ?>) m)
                                .map(m -> Objects.toString(m.get("rule_name"), "")))
                .as(
                        "Step: для bff ожидается правило из сидов Flyway V1 (CPU_USAGE/CPU_LIMITS > 0.85), rule_name=%s"
                                .formatted(highCpuRuleName))
                .anyMatch(highCpuRuleName::equals);

        assertThat(
                        bffRecs.stream()
                                .filter(Map.class::isInstance)
                                .map(m -> (Map<?, ?>) m)
                                .map(m -> Objects.toString(m.get("formula"), "")))
                .as("Step: в ответе видна формула methodology v2 (окна max_w30 / пороги T_*)")
                .anyMatch(
                        f ->
                                f.contains("CPU_LIMITS")
                                        && f.contains("CPU_USAGE")
                                        && f.contains("T_cpu_high"));
    }
}


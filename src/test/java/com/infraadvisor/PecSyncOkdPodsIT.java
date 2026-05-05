package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Контракт: {@code PUT /product-env-config} с полным объектом {@code okd} (включая {@code pods}) вызывает
 * синхронизацию {@code okd_pod}, как и POST.
 */
public class PecSyncOkdPodsIT extends PostgresIntegrationTestBase {

    @Autowired private TestRestTemplate rest;
    @Autowired private JdbcTemplate jdbc;

    @Test
    @DisplayName("PUT /product-env-config: okd с pods создаёт okd_pod для PEC test (SNP)")
    void putPecWithOkdPodsSyncsOkdPodRows() {
        Integer pecId =
                jdbc.queryForObject(
                        """
                        SELECT pec.id
                        FROM product_environment pec
                        JOIN product p ON p.id = pec.product_id
                        JOIN environment e ON e.id = pec.environment_id
                        WHERE p.code = 'SNP' AND e.code = 'test'
                        LIMIT 1
                        """,
                        Integer.class);
        Integer okdId =
                jdbc.queryForObject(
                        "SELECT id FROM okd WHERE product_environment_id = ? LIMIT 1", Integer.class, pecId);
        Integer svcBId =
                jdbc.queryForObject(
                        """
                        SELECT c.id
                        FROM container c
                        JOIN product p ON p.id = c.product_id
                        WHERE p.code = 'SNP' AND c.code = 'svc-b'
                        LIMIT 1
                        """,
                        Integer.class);

        assertThat(pecId).isNotNull();
        assertThat(okdId).isNotNull();
        assertThat(svcBId).isNotNull();

        Integer podsBefore =
                jdbc.queryForObject(
                        "SELECT COUNT(*)::int FROM okd_pod WHERE okd_id = ? AND container_id = ?",
                        Integer.class,
                        okdId,
                        svcBId);
        assertThat(podsBefore).as("svc-b не привязан к test OKD в сиде").isZero();

        Map<String, Object> okd = new LinkedHashMap<>();
        okd.put("namespace", "ns-test");
        okd.put("pods", List.of(Map.of("service_id", svcBId)));
        Map<String, Object> body = Map.of("okd", okd);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(body, headers);

        try {
            ResponseEntity<String> resp =
                    rest.exchange("/product-env-config/" + pecId, HttpMethod.PUT, entity, String.class);
            assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();

            Integer podsAfter =
                    jdbc.queryForObject(
                            "SELECT COUNT(*)::int FROM okd_pod WHERE okd_id = ? AND container_id = ?",
                            Integer.class,
                            okdId,
                            svcBId);
            assertThat(podsAfter).isEqualTo(1);
        } finally {
            jdbc.update("DELETE FROM okd_pod WHERE okd_id = ? AND container_id = ?", okdId, svcBId);
        }
    }
}

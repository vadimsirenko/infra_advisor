package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/**
 * Регресс на JSONB в okd_collect_config / virtual_machine_collect_config:
 * request_data хранится как jsonb и должен приходить как JSON структура.
 */
public class OkdVmMetricsJsonbIT extends PostgresIntegrationTestBase {

    @Autowired private TestRestTemplate rest;

    @Test
    void okdMetrics_doesNotFailWhenRequestDataIsJsonb() {
        int okdId = firstId("/okd/");
        int metricId = firstMetricIdByInfraType("okd");

        // Запишем request_data в jsonb через API template.
        rest.postForEntity(
                "/okd/%d/metrics/%d/template".formatted(okdId, metricId),
                Map.of("enabled", true, "request_data", Map.of("query", "up")),
                Map.class);

        ResponseEntity<List<Map<String, Object>>> resp =
                rest.exchange(
                        "/okd/%d/metrics".formatted(okdId),
                        HttpMethod.GET,
                        null,
                        new ParameterizedTypeReference<>() {});

        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getBody()).isNotNull();

        Map<String, Object> row =
                resp.getBody().stream()
                        .filter(m -> ((Number) m.get("metric_id")).intValue() == metricId)
                        .findFirst()
                        .orElse(null);
        assertThat(row).isNotNull();
        assertThat(row.get("request_data")).isInstanceOfAny(Map.class, List.class);
    }

    @Test
    void vmMetrics_doesNotFailWhenRequestDataIsJsonb() {
        int vmId = firstId("/virtual-machine/");
        int metricId = firstMetricIdByInfraType("vm");

        rest.postForEntity(
                "/virtual-machine/%d/metrics/%d/template".formatted(vmId, metricId),
                Map.of("enabled", true, "request_data", Map.of("query", "up")),
                Map.class);

        ResponseEntity<List<Map<String, Object>>> resp =
                rest.exchange(
                        "/virtual-machine/%d/metrics".formatted(vmId),
                        HttpMethod.GET,
                        null,
                        new ParameterizedTypeReference<>() {});

        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getBody()).isNotNull();

        Map<String, Object> row =
                resp.getBody().stream()
                        .filter(m -> ((Number) m.get("metric_id")).intValue() == metricId)
                        .findFirst()
                        .orElse(null);
        assertThat(row).isNotNull();
        assertThat(row.get("request_data")).isInstanceOfAny(Map.class, List.class);
    }

    private int firstId(String path) {
        ResponseEntity<List<Map<String, Object>>> resp =
                rest.exchange(path, HttpMethod.GET, null, new ParameterizedTypeReference<>() {});
        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody()).isNotEmpty();
        return ((Number) resp.getBody().get(0).get("id")).intValue();
    }

    private int firstMetricIdByInfraType(String infraType) {
        ResponseEntity<List<Map<String, Object>>> resp =
                rest.exchange(
                        "/metric-catalog/?limit=5000",
                        HttpMethod.GET,
                        null,
                        new ParameterizedTypeReference<>() {});
        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody()).isNotEmpty();
        Map<String, Object> row =
                resp.getBody().stream()
                        .filter(m -> infraType.equals(m.get("infra_type")))
                        .findFirst()
                        .orElse(null);
        assertThat(row).isNotNull();
        return ((Number) row.get("id")).intValue();
    }
}


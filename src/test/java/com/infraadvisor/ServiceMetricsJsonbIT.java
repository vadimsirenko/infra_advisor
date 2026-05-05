package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * Регресс на JSONB в container_collect_config.request_data:
 * раньше оно могло прийти как PGobject и падало при (JsonNode) rs.getObject(...).
 */
public class ServiceMetricsJsonbIT extends PostgresIntegrationTestBase {

    @Autowired private TestRestTemplate rest;

    @Test
    void serviceMetrics_doesNotFailWhenRequestDataIsJsonb() {
        int serviceId = firstId("/service/");
        int metricId = firstMetricIdForService(serviceId);

        // Запишем request_data в jsonb через API upsert collect-config.
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        String body =
                """
                {
                  "container_id": %d,
                  "metric_id": %d,
                  "handler_type": "prometheus",
                  "request_data": { "query": "up" },
                  "interval_sec": 60,
                  "enabled": true
                }
                """
                        .formatted(serviceId, metricId);
        rest.exchange("/collect-config/upsert", HttpMethod.POST, new HttpEntity<>(body, h), Map.class);

        ResponseEntity<List<Map<String, Object>>> resp =
                rest.exchange(
                        "/service/%d/metrics".formatted(serviceId),
                        HttpMethod.GET,
                        null,
                        new ParameterizedTypeReference<>() {});

        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody()).isNotEmpty();

        Map<String, Object> row =
                resp.getBody().stream().filter(m -> ((Number) m.get("metric_id")).intValue() == metricId).findFirst().orElse(null);
        assertThat(row).isNotNull();
        assertThat(row.get("request_data")).isInstanceOfAny(Map.class, List.class);
    }

    private int firstMetricIdForService(int serviceId) {
        ResponseEntity<List<Map<String, Object>>> resp =
                rest.exchange(
                        "/service/%d/metrics".formatted(serviceId),
                        HttpMethod.GET,
                        null,
                        new ParameterizedTypeReference<>() {});
        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody()).isNotEmpty();
        return ((Number) resp.getBody().get(0).get("metric_id")).intValue();
    }

    private int firstId(String path) {
        ResponseEntity<List<Map<String, Object>>> resp =
                rest.exchange(path, HttpMethod.GET, null, new ParameterizedTypeReference<>() {});
        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody()).isNotEmpty();
        return ((Number) resp.getBody().get(0).get("id")).intValue();
    }
}


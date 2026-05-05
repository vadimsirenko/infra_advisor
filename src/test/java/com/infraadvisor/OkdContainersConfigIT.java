package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;

public class OkdContainersConfigIT extends PostgresIntegrationTestBase {

    @Autowired private TestRestTemplate rest;

    @Test
    @DisplayName("API /service: возвращает okd_container среди сервисов")
    void servicesEndpointReturnsOkdContainerInfraType() {
        ResponseEntity<List> resp = rest.getForEntity("/service/?product_id=&environment_id=&infra_type=", List.class);
        assertThat(resp.getStatusCode().is2xxSuccessful())
                .as("Step: GET /service/ с пустыми фильтрами возвращает 2xx (не 400)")
                .isTrue();
        List<?> rows = resp.getBody();
        assertThat(rows).as("Step: тело ответа должно быть массивом").isNotNull();

        // list is via okd_pod -> okd -> pec, so at least one record should appear
        assertThat(rows.size()).as("Step: должны быть сервисы из seed").isGreaterThan(0);

        boolean anyOkdContainer =
                rows.stream()
                        .filter(Map.class::isInstance)
                        .map(Map.class::cast)
                        .anyMatch(m -> "okd_container".equals(String.valueOf(m.get("infra_type"))));
        assertThat(anyOkdContainer).as("Step: среди сервисов есть infra_type=okd_container").isTrue();
    }

    @Test
    @DisplayName("API /service/{id}/metrics: фильтрует каталог по okd_container и содержит CPU_USAGE")
    void serviceMetricsEndpointFiltersByOkdContainer() {
        ResponseEntity<Map> svcResp = rest.getForEntity("/service/1", Map.class);
        assertThat(svcResp.getStatusCode().is2xxSuccessful())
                .as("Step: GET /service/1 возвращает 2xx")
                .isTrue();
        Map<?, ?> svc = svcResp.getBody();
        assertThat(svc).as("Step: тело /service/1 должно быть объектом").isNotNull();
        Object id = svc.get("id");
        assertThat(id).as("Step: service.id должен быть заполнен").isNotNull();

        ResponseEntity<List> metricsResp =
                rest.getForEntity("/service/" + id + "/metrics?catalog_infra_type=okd_container", List.class);
        assertThat(metricsResp.getStatusCode().is2xxSuccessful())
                .as("Step: GET /service/{id}/metrics?catalog_infra_type=okd_container возвращает 2xx")
                .isTrue();
        List<?> ms = metricsResp.getBody();
        assertThat(ms).as("Step: тело ответа должно быть массивом метрик").isNotNull();

        boolean anyCpuUsage =
                ms.stream()
                        .filter(Map.class::isInstance)
                        .map(Map.class::cast)
                        .anyMatch(m -> "CPU_USAGE".equals(String.valueOf(m.get("metric_code"))));
        assertThat(anyCpuUsage).as("Step: в списке метрик должна быть CPU_USAGE").isTrue();
    }
}


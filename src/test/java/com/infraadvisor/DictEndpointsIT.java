package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;

public class DictEndpointsIT extends PostgresIntegrationTestBase {

    @Autowired private TestRestTemplate rest;
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName("Dict /dict/infra-types: содержит okd_container")
    void infraTypesContainOkdContainer() {
        ResponseEntity<List> resp = rest.getForEntity("/dict/infra-types", List.class);
        assertThat(resp.getStatusCode().is2xxSuccessful())
                .as("Step: GET /dict/infra-types возвращает 2xx")
                .isTrue();
        List<?> rows = resp.getBody();
        assertThat(rows).as("Step: тело ответа должно быть массивом").isNotNull();

        boolean found =
                rows.stream()
                        .filter(Map.class::isInstance)
                        .map(Map.class::cast)
                        .anyMatch(m -> "okd_container".equals(String.valueOf(m.get("code"))));
        assertThat(found).as("Step: справочник infra_type содержит okd_container").isTrue();
    }

    @Test
    @DisplayName("Dict /dict/handler-types: содержит prometheus")
    void handlerTypesContainPrometheus() {
        ResponseEntity<List> resp = rest.getForEntity("/dict/handler-types", List.class);
        assertThat(resp.getStatusCode().is2xxSuccessful())
                .as("Step: GET /dict/handler-types возвращает 2xx")
                .isTrue();
        List<?> rows = resp.getBody();
        assertThat(rows).as("Step: тело ответа должно быть массивом").isNotNull();

        boolean found =
                rows.stream()
                        .filter(Map.class::isInstance)
                        .map(Map.class::cast)
                        .anyMatch(m -> "prometheus".equals(String.valueOf(m.get("code"))));
        assertThat(found).as("Step: справочник handler_type содержит prometheus").isTrue();
    }

    @Test
    @DisplayName("Ops /report/metric-probe: отдаёт строки отчёта")
    void metricProbeReportEndpointWorks() throws Exception {
        ResponseEntity<String> resp = rest.getForEntity("/report/metric-probe?limit=10", String.class);
        assertThat(resp.getStatusCode().is2xxSuccessful())
                .as(
                        "Step: GET /report/metric-probe возвращает 2xx (status=%s body=%s)"
                                .formatted(resp.getStatusCode(), resp.getBody()))
                .isTrue();

        String body = resp.getBody();
        assertThat(body).as("Step: тело ответа не пустое").isNotBlank();

        JsonNode json = mapper.readTree(body);
        JsonNode rows = json.isArray() ? json : json.path("rows");
        assertThat(rows.isArray())
                .as("Step: ответ должен быть JSON array, либо объект с полем rows=array (actual=%s)".formatted(json.getNodeType()))
                .isTrue();
        assertThat(rows.size()).as("Step: отчёт не должен быть пустым на test seed").isGreaterThan(0);
    }
}


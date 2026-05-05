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
 * Регресс на JSONB в metric_catalog.default_request_template:
 * UI и разные сервисы ожидают, что поле приходит как JSON-объект, а не ломает маппинг.
 */
public class MetricCatalogJsonbIT extends PostgresIntegrationTestBase {

    @Autowired private TestRestTemplate rest;

    @Test
    void metricCatalog_list_containsDefaultRequestTemplateAsJson() {
        ResponseEntity<List<Map<String, Object>>> resp =
                rest.exchange(
                        "/metric-catalog/?limit=50",
                        HttpMethod.GET,
                        null,
                        new ParameterizedTypeReference<>() {});

        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody()).isNotEmpty();

        // На сидовых данных default_request_template в каталоге существует и должен быть JSON-объектом.
        Map<String, Object> any = resp.getBody().stream().filter(m -> m.containsKey("default_request_template")).findFirst().orElse(null);
        assertThat(any).isNotNull();

        Object tpl = any.get("default_request_template");
        // Jackson в TestRestTemplate раскладывает JSON как Map/List.
        assertThat(tpl).isInstanceOfAny(Map.class, List.class);
    }
}


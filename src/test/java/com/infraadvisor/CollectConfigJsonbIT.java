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
 * Регресс на JSONB в collect_config.request_data:
 * если в БД лежит JSONB, он должен приходить в API как JSON-объект/массив, а не ломать десериализацию.
 */
public class CollectConfigJsonbIT extends PostgresIntegrationTestBase {

    @Autowired private TestRestTemplate rest;

    @Test
    void collectConfig_list_doesNotFailWhenRequestDataIsJsonb() {
        // В сидовых данных могут быть как пустые, так и заполненные request_data.
        ResponseEntity<List<Map<String, Object>>> resp =
                rest.exchange(
                        "/collect-config?limit=200",
                        HttpMethod.GET,
                        null,
                        new ParameterizedTypeReference<>() {});

        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getBody()).isNotNull();

        // Если request_data присутствует — он должен быть структурой JSON.
        resp.getBody().stream()
                .filter(m -> m.get("request_data") != null)
                .findFirst()
                .ifPresent(
                        row -> {
                            Object rd = row.get("request_data");
                            assertThat(rd).isInstanceOfAny(Map.class, List.class);
                        });
    }
}


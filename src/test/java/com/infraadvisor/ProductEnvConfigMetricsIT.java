package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/**
 * Регресс-тест на проблему "jsonb -> PGobject": UI вкладка "Конфигурация → Продукты → Контуры"
 * дергает {@code GET /product-env-config/{pecId}/metrics}. Раньше это падало с ClassCastException.
 *
 * <p>Проверяем минимально:
 * - эндпоинт не падает 500
 * - возвращается список, и у элементов есть вложенный JSON (default_request_template),
 *   который обязан десериализоваться как Map (а не строка/ошибка).
 */
public class ProductEnvConfigMetricsIT extends PostgresIntegrationTestBase {

    @Autowired private TestRestTemplate rest;

    @Test
    void pecMetrics_doesNotFailOnJsonbColumns() {
        // В сидовых данных есть PEC с id=1 (Flyway + fill_data_tests.sql).
        ResponseEntity<java.util.List<java.util.Map<String, Object>>> resp =
                rest.exchange(
                        "/product-env-config/1/metrics",
                        HttpMethod.GET,
                        null,
                        new ParameterizedTypeReference<>() {});

        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody()).isNotEmpty();

        // Проверяем, что вложенный JSON реально пришёл структурой, а не упал при маппинге.
        Object first = resp.getBody().get(0).get("default_request_template");
        assertThat(first).isInstanceOfAny(java.util.Map.class, java.util.List.class);
    }
}


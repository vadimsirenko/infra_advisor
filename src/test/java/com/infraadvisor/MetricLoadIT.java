package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.infraadvisor.dto.MetricLoadDtos.MetricLoadRequest;
import com.infraadvisor.dto.MetricLoadDtos.MetricLoadResult;
import com.infraadvisor.service.prometheus.PrometheusRangeQueryClient;
import com.infraadvisor.service.prometheus.PrometheusRangeQueryClient.HttpResult;
import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

public class MetricLoadIT extends PostgresIntegrationTestBase {

    @MockBean private PrometheusRangeQueryClient prometheusRangeQueryClient;

    @Autowired private TestRestTemplate rest;
    @Autowired private JdbcTemplate jdbc;

    @Test
    @DisplayName("POST /metric/load: парсит ответ Prometheus и сохраняет точки в БД")
    void postMetricLoadPersistsPoints() throws Exception {
        when(prometheusRangeQueryClient.queryRange(anyString(), anyLong(), anyLong(), anyInt()))
                .thenReturn(
                        new HttpResult(
                                200,
                                """
                                {"status":"success","data":{"resultType":"matrix","result":[
                                  {"metric":{"__name__":"up","container":"bff","namespace":"ns-dev"},
                                   "values":[["946684800","0.42"],["946684860","0.9"]]}
                                ]}}
                                """));

        Integer metricId =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE code='CPU_USAGE' AND infra_type='okd_container'",
                        Integer.class);
        assertThat(metricId).as("Precondition: в Flyway (V2) есть метрика CPU_USAGE okd_container").isNotNull();
        Integer ctId =
                jdbc.queryForObject(
                        "SELECT id FROM collect_target WHERE infra_type='okd_container' LIMIT 1",
                        Integer.class);
        assertThat(ctId).as("Precondition: в fill_data_tests.sql есть collect_target okd_container").isNotNull();

        MetricLoadRequest req =
                new MetricLoadRequest(
                        metricId,
                        ctId,
                        null,
                        null,
                        null,
                        null,
                        "2000-01-01T00:00:00Z",
                        "2000-01-01T00:15:00Z",
                        60);
        ResponseEntity<MetricLoadResult> resp =
                rest.postForEntity("/metric/load", req, MetricLoadResult.class);
        assertThat(resp.getStatusCode().is2xxSuccessful())
                .as("Step: POST /metric/load возвращает 2xx")
                .isTrue();
        assertThat(resp.getBody()).as("Step: тело ответа MetricLoadResult должно быть заполнено").isNotNull();
        assertThat(resp.getBody().pointsWritten())
                .as("Step: сервис должен записать ровно 2 точки из mocked ответа Prometheus")
                .isEqualTo(2);
        assertThat(resp.getBody().collectTargetId())
                .as("Step: collectTargetId в результате соответствует запросу")
                .isEqualTo(ctId);

        Integer cnt =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM metrics WHERE collect_target_id = ? AND metric_id = ?",
                        Integer.class,
                        ctId,
                        metricId);
        assertThat(cnt)
                .as("Step: в таблице metrics появились точки для collect_target_id=%s metric_id=%s".formatted(ctId, metricId))
                .isGreaterThanOrEqualTo(2);
    }
}

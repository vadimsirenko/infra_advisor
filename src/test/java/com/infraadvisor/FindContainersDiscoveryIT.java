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
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/** Integration tests for FIND_CONTAINERS discovery behavior in {@code MetricLoadService}. */
public class FindContainersDiscoveryIT extends PostgresIntegrationTestBase {

    @MockBean private PrometheusRangeQueryClient prometheusRangeQueryClient;

    @Autowired private TestRestTemplate rest;
    @Autowired private JdbcTemplate jdbc;

    @Test
    @DisplayName("FIND_CONTAINERS: пустой ответ Prometheus не создаёт контейнеры/okd_pod")
    void findContainersEmptyResultDoesNotCreateAnything() throws Exception {
        Ctx ctx = ctx();

        int before =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM container WHERE code='new-svc' AND product_id = (SELECT id FROM product WHERE code='SNP' LIMIT 1)",
                        Integer.class);
        assertThat(before).as("Precondition: контейнера new-svc ещё нет").isEqualTo(0);

        when(prometheusRangeQueryClient.queryRange(anyString(), anyLong(), anyLong(), anyInt()))
                .thenReturn(
                        new HttpResult(
                                200,
                                """
                                {"status":"success","data":{"resultType":"matrix","result":[]}}
                                """));

        ResponseEntity<MetricLoadResult> resp =
                rest.postForEntity("/metric/load", request(ctx.okdMetricId, ctx.okdCtId), MetricLoadResult.class);
        assertThat(resp.getStatusCode().is2xxSuccessful()).as("Step: POST /metric/load возвращает 2xx").isTrue();
        assertThat(resp.getBody()).as("Step: тело ответа MetricLoadResult заполнено").isNotNull();
        assertThat(resp.getBody().pointsWritten())
                .as("Step: при пустом result pointsWritten=0")
                .isEqualTo(0);

        int after =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM container WHERE code='new-svc' AND product_id = (SELECT id FROM product WHERE code='SNP' LIMIT 1)",
                        Integer.class);
        assertThat(after).as("Step: контейнер new-svc не был создан").isEqualTo(0);
    }

    @Test
    @DisplayName("FIND_CONTAINERS: создаёт новый контейнер и okd_pod с replic_count=2 (по двум pod)")
    void findContainersCreatesNewContainerWithTwoReplicas() throws Exception {
        Ctx ctx = ctx();

        int before =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM container WHERE code='new-svc' AND product_id = (SELECT id FROM product WHERE code='SNP' LIMIT 1)",
                        Integer.class);
        assertThat(before).as("Precondition: контейнера new-svc ещё нет").isEqualTo(0);

        // new-svc appears in 2 pods => replicas=2
        when(prometheusRangeQueryClient.queryRange(anyString(), anyLong(), anyLong(), anyInt()))
                .thenReturn(
                        new HttpResult(
                                200,
                                """
                                {"status":"success","data":{"resultType":"matrix","result":[
                                  {"metric":{"namespace":"%s","pod":"p1","container":"new-svc"},"values":[["100","1"]]},
                                  {"metric":{"namespace":"%s","pod":"p2","container":"new-svc"},"values":[["100","1"]]}
                                ]}}
                                """.formatted(ctx.namespace, ctx.namespace)));

        ResponseEntity<MetricLoadResult> resp =
                rest.postForEntity("/metric/load", request(ctx.okdMetricId, ctx.okdCtId), MetricLoadResult.class);
        assertThat(resp.getStatusCode().is2xxSuccessful()).as("Step: POST /metric/load возвращает 2xx").isTrue();

        Integer id =
                jdbc.queryForObject(
                        "SELECT id FROM container WHERE code='new-svc' AND product_id = (SELECT id FROM product WHERE code='SNP' LIMIT 1) LIMIT 1",
                        Integer.class);
        assertThat(id).as("Step: контейнер new-svc создан").isNotNull();

        Integer rep =
                jdbc.queryForObject(
                        "SELECT replic_count FROM okd_pod WHERE okd_id = ? AND container_id = ? ORDER BY id DESC LIMIT 1",
                        Integer.class,
                        ctx.okdId,
                        id);
        assertThat(rep).as("Step: replic_count=2 (контейнер увидели в двух pod)").isEqualTo(2);

        Integer countOkdPod =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM okd_pod WHERE okd_id = ? AND container_id = ?",
                        Integer.class,
                        ctx.okdId,
                        id);
        assertThat(countOkdPod).as("Step: okd_pod маппинг создаётся один раз (без дублей)").isEqualTo(1);
    }

    @Test
    @DisplayName("FIND_CONTAINERS: обновляет replic_count существующего контейнера без дублей okd_pod")
    void findContainersUpdatesReplicasForExistingContainerWithoutDuplicates() throws Exception {
        Ctx ctx = ctx();

        // 1st run: svc-a appears in 2 pods, svc-b in 1 pod; "POD" should be ignored.
        when(prometheusRangeQueryClient.queryRange(anyString(), anyLong(), anyLong(), anyInt()))
                .thenReturn(
                        new HttpResult(
                                200,
                                """
                                {"status":"success","data":{"resultType":"matrix","result":[
                                  {"metric":{"namespace":"%s","pod":"p1","container":"svc-a"},"values":[["100","1"]]},
                                  {"metric":{"namespace":"%s","pod":"p2","container":"svc-a"},"values":[["100","1"]]},
                                  {"metric":{"namespace":"%s","pod":"p9","container":"svc-b"},"values":[["100","1"]]},
                                  {"metric":{"namespace":"%s","pod":"pX","container":"POD"},"values":[["100","1"]]}
                                ]}}
                                """.formatted(ctx.namespace, ctx.namespace, ctx.namespace, ctx.namespace)));

        ResponseEntity<MetricLoadResult> resp1 =
                rest.postForEntity("/metric/load", request(ctx.okdMetricId, ctx.okdCtId), MetricLoadResult.class);
        assertThat(resp1.getStatusCode().is2xxSuccessful()).as("Step: 1st run /metric/load возвращает 2xx").isTrue();

        Integer aId = jdbc.queryForObject("SELECT id FROM container WHERE code='svc-a' LIMIT 1", Integer.class);
        Integer bId = jdbc.queryForObject("SELECT id FROM container WHERE code='svc-b' LIMIT 1", Integer.class);
        assertThat(aId).as("Precondition: контейнер svc-a существует в seed").isNotNull();
        assertThat(bId).as("Precondition: контейнер svc-b существует в seed").isNotNull();

        Integer repA =
                jdbc.queryForObject(
                        "SELECT replic_count FROM okd_pod WHERE okd_id = ? AND container_id = ? ORDER BY id DESC LIMIT 1",
                        Integer.class,
                        ctx.okdId,
                        aId);
        Integer repB =
                jdbc.queryForObject(
                        "SELECT replic_count FROM okd_pod WHERE okd_id = ? AND container_id = ? ORDER BY id DESC LIMIT 1",
                        Integer.class,
                        ctx.okdId,
                        bId);
        assertThat(repA).as("Step: после 1st run replic_count(svc-a)=2").isEqualTo(2);
        assertThat(repB).as("Step: после 1st run replic_count(svc-b)=1").isEqualTo(1);

        // 2nd run: svc-a now appears in 3 pods → replic_count should update; svc-b disappears → keep last known.
        when(prometheusRangeQueryClient.queryRange(anyString(), anyLong(), anyLong(), anyInt()))
                .thenReturn(
                        new HttpResult(
                                200,
                                """
                                {"status":"success","data":{"resultType":"matrix","result":[
                                  {"metric":{"namespace":"%s","pod":"p1","container":"svc-a"},"values":[["100","1"]]},
                                  {"metric":{"namespace":"%s","pod":"p2","container":"svc-a"},"values":[["100","1"]]},
                                  {"metric":{"namespace":"%s","pod":"p3","container":"svc-a"},"values":[["100","1"]]}
                                ]}}
                                """.formatted(ctx.namespace, ctx.namespace, ctx.namespace)));

        ResponseEntity<MetricLoadResult> resp2 =
                rest.postForEntity("/metric/load", request(ctx.okdMetricId, ctx.okdCtId), MetricLoadResult.class);
        assertThat(resp2.getStatusCode().is2xxSuccessful()).as("Step: 2nd run /metric/load возвращает 2xx").isTrue();

        Integer repA2 =
                jdbc.queryForObject(
                        "SELECT replic_count FROM okd_pod WHERE okd_id = ? AND container_id = ? ORDER BY id DESC LIMIT 1",
                        Integer.class,
                        ctx.okdId,
                        aId);
        assertThat(repA2).as("Step: после 2nd run replic_count(svc-a) обновился на 3").isEqualTo(3);

        Integer countOkdPodA =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM okd_pod WHERE okd_id = ? AND container_id = ?",
                        Integer.class,
                        ctx.okdId,
                        aId);
        // Must remain a single logical mapping row; discovery updates replic_count, not duplicates.
        assertThat(countOkdPodA).as("Step: okd_pod для svc-a не задублился").isEqualTo(1);
    }

    private record Ctx(int okdMetricId, int okdCtId, int okdId, String namespace) {}

    private Ctx ctx() {
        Integer okdMetricId =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE code='FIND_CONTAINERS' AND infra_type='okd' LIMIT 1",
                        Integer.class);
        Integer okdCtId =
                jdbc.queryForObject(
                        "SELECT id FROM collect_target WHERE infra_type='okd' ORDER BY id LIMIT 1",
                        Integer.class);
        Integer okdId =
                jdbc.queryForObject("SELECT okd_id FROM collect_target WHERE id = ?", Integer.class, okdCtId);
        String namespace =
                jdbc.queryForObject("SELECT namespace FROM okd WHERE id = ?", String.class, okdId);
        assertThat(okdMetricId).as("Precondition: в metric_catalog есть FIND_CONTAINERS/okd").isNotNull();
        assertThat(okdCtId).as("Precondition: в fill_data_tests.sql есть collect_target okd").isNotNull();
        assertThat(okdId).as("Precondition: collect_target okd ссылается на okd").isNotNull();
        assertThat(namespace).as("Precondition: у okd заполнен namespace").isNotBlank();
        return new Ctx(okdMetricId, okdCtId, okdId, namespace);
    }

    private static MetricLoadRequest request(int metricId, int collectTargetId) {
        return new MetricLoadRequest(
                metricId,
                collectTargetId,
                null,
                null,
                null,
                null,
                LocalDate.now().minusDays(1) + "T00:00:00Z",
                LocalDate.now().minusDays(1) + "T23:59:59Z",
                60);
    }
}


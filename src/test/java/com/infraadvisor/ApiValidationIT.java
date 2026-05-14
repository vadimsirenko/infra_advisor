package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.dto.MetricLoadDtos.MetricLoadRequest;
import com.infraadvisor.dto.MetricLoadDtos.MetricLoadResult;
import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import java.time.LocalDate;
import java.util.LinkedHashMap;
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
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;

public class ApiValidationIT extends PostgresIntegrationTestBase {

    @Autowired private TestRestTemplate rest;
    @Autowired private JdbcTemplate jdbc;

    @Test
    @DisplayName("/metric/load: 400 when to_ts < from_ts or invalid ISO")
    void metricLoadRejectsBadDateRange() {
        int metricId =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE infra_type='okd_container' AND code='CPU_USAGE' LIMIT 1",
                        Integer.class);
        int ctId =
                jdbc.queryForObject(
                        "SELECT id FROM collect_target WHERE infra_type='okd_container' ORDER BY id LIMIT 1",
                        Integer.class);

        MetricLoadRequest badRange =
                new MetricLoadRequest(
                        metricId,
                        ctId,
                        null,
                        null,
                        null,
                        null,
                        "2026-04-02T00:00:00Z",
                        "2026-04-01T00:00:00Z",
                        60);
        ResponseEntity<Map> r1 = rest.postForEntity("/metric/load", badRange, Map.class);
        assertThat(r1.getStatusCode().value()).isEqualTo(400);

        MetricLoadRequest badIso =
                new MetricLoadRequest(metricId, ctId, null, null, null, null, "not-iso", "also-bad", 60);
        ResponseEntity<Map> r2 = rest.postForEntity("/metric/load", badIso, Map.class);
        assertThat(r2.getStatusCode().value()).isEqualTo(400);
    }

    @Test
    @DisplayName("/analyze-resource: 400 for unsupported infra_type")
    void analyzeResourceRejectsUnsupportedInfra() {
        Map<String, Object> body =
                Map.of(
                        "infra_type",
                        "docker",
                        "from_ts",
                        LocalDate.now().minusDays(1) + "T00:00:00Z",
                        "to_ts",
                        LocalDate.now() + "T23:59:59Z");
        ResponseEntity<Map> resp = rest.postForEntity("/analyze-resource", body, Map.class);
        assertThat(resp.getStatusCode().value()).isEqualTo(400);
    }

    @Test
    @DisplayName("Service CRUD returns 404 on missing id")
    void serviceCrudReturns404OnMissing() {
        ResponseEntity<Map> resp = rest.getForEntity("/service/99999999", Map.class);
        assertThat(resp.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    @DisplayName("/metric: 400 when missing required from_ts/to_ts")
    void metricListRejectsMissingDates() {
        ResponseEntity<Map> resp = rest.getForEntity("/metric?service_id=1", Map.class);
        assertThat(resp.getStatusCode().value()).isEqualTo(400);
    }

    @Test
    @DisplayName("PUT /recommendation-rules/{id}: частичное обновление (только name)")
    void recommendationRulesPartialPutUpdatesName() {
        int id = jdbc.queryForObject("SELECT id FROM recommendation_rule ORDER BY id LIMIT 1", Integer.class);
        String original = jdbc.queryForObject("SELECT name FROM recommendation_rule WHERE id = ?", String.class, id);
        String newName = "tmp_it_" + id + "_" + System.nanoTime();
        rest.put("/recommendation-rules/" + id, Map.of("name", newName));
        assertThat(jdbc.queryForObject("SELECT name FROM recommendation_rule WHERE id = ?", String.class, id))
                .isEqualTo(newName);
        jdbc.update("UPDATE recommendation_rule SET name = ? WHERE id = ?", original, id);
    }

    @Test
    @DisplayName("POST /okd: 409 если для продукта и контура OKD уже задан namespace")
    void createOkdReturns409WhenOkdAlreadyExists() {
        ProductEnvIds ids =
                jdbc.queryForObject(
                        """
                        SELECT pec.product_id AS pid, pec.environment_id AS eid
                        FROM product_environment pec
                        JOIN product p ON p.id = pec.product_id
                        JOIN environment e ON e.id = pec.environment_id
                        WHERE p.code = 'SNP' AND e.code = 'dev'
                        LIMIT 1
                        """,
                        (rs, i) -> new ProductEnvIds(rs.getInt("pid"), rs.getInt("eid")));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("product_id", ids.productId());
        body.put("environment_id", ids.environmentId());
        body.put("namespace", "ns-duplicate-attempt");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<Map> resp = rest.postForEntity("/okd", new HttpEntity<>(body, headers), Map.class);

        assertThat(resp.getStatusCode().value()).isEqualTo(409);
    }

    @Test
    @DisplayName("POST /okd-pod: 409 при повторной привязке того же сервиса к тому же OKD")
    void createOkdPodReturns409OnDuplicatePair() {
        OkdPodIds ids =
                jdbc.queryForObject(
                        """
                        SELECT o.id AS okd_id, c.id AS service_id
                        FROM okd_pod op
                        JOIN okd o ON o.id = op.okd_id
                        JOIN container c ON c.id = op.container_id
                        JOIN product_environment pec ON pec.id = o.product_environment_id
                        JOIN environment e ON e.id = pec.environment_id
                        WHERE e.code = 'dev' AND c.code = 'bff'
                        LIMIT 1
                        """,
                        (rs, i) -> new OkdPodIds(rs.getInt("okd_id"), rs.getInt("service_id")));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("okd_id", ids.okdId());
        body.put("service_id", ids.serviceId());

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<Map> resp = rest.postForEntity("/okd-pod", new HttpEntity<>(body, headers), Map.class);

        assertThat(resp.getStatusCode().value()).isEqualTo(409);
    }

    @Test
    @DisplayName("PATCH /okd-pod/{id}: 409 при переносе на OKD, где этот сервис уже привязан")
    void patchOkdPodReturns409WhenTargetOkdAlreadyHasSameService() {
        OkdPodMoveCtx ctx =
                jdbc.queryForObject(
                        """
                        SELECT op_dev.id AS dev_pod_id,
                               o_test.id AS test_okd_id,
                               c.id AS service_id
                        FROM okd_pod op_dev
                        JOIN okd o_dev ON o_dev.id = op_dev.okd_id
                        JOIN container c ON c.id = op_dev.container_id
                        JOIN product_environment pec_dev ON pec_dev.id = o_dev.product_environment_id
                        JOIN environment e_dev ON e_dev.id = pec_dev.environment_id
                        JOIN product p ON p.id = pec_dev.product_id
                        JOIN product_environment pec_test ON pec_test.product_id = p.id
                        JOIN environment e_test ON e_test.id = pec_test.environment_id AND e_test.code = 'test'
                        JOIN okd o_test ON o_test.product_environment_id = pec_test.id
                        WHERE e_dev.code = 'dev' AND c.code = 'bff'
                        LIMIT 1
                        """,
                        (rs, i) ->
                                new OkdPodMoveCtx(rs.getInt("dev_pod_id"), rs.getInt("test_okd_id"), rs.getInt("service_id")));

        jdbc.update("DELETE FROM okd_pod WHERE okd_id = ? AND container_id = ?", ctx.testOkdId(), ctx.serviceId());
        jdbc.update(
                "INSERT INTO okd_pod (okd_id, container_id, replic_count) VALUES (?, ?, 1)",
                ctx.testOkdId(),
                ctx.serviceId());

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> patchBody = Map.of("okd_id", ctx.testOkdId());

        // Важно для Windows/JDK HttpURLConnection: по умолчанию RestTemplate может не уметь PATCH.
        // JdkClientHttpRequestFactory поддерживает PATCH через java.net.http.HttpClient.
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());

        ResponseEntity<Map> resp =
                rest.exchange(
                        "/okd-pod/" + ctx.devPodId(),
                        HttpMethod.PATCH,
                        new HttpEntity<>(patchBody, headers),
                        Map.class);

        assertThat(resp.getStatusCode().value()).isEqualTo(409);

        jdbc.update("DELETE FROM okd_pod WHERE okd_id = ? AND container_id = ?", ctx.testOkdId(), ctx.serviceId());
    }

    @Test
    @DisplayName("/metric/load: 404 при несуществующем metric_id")
    void metricLoadReturns404WhenMetricMissing() {
        int ctId =
                jdbc.queryForObject(
                        "SELECT id FROM collect_target WHERE infra_type='okd_container' ORDER BY id LIMIT 1",
                        Integer.class);
        MetricLoadRequest req =
                new MetricLoadRequest(
                        9_999_999,
                        ctId,
                        null,
                        null,
                        null,
                        null,
                        "2026-01-01T00:00:00Z",
                        "2026-01-01T01:00:00Z",
                        60);
        ResponseEntity<Map> resp = rest.postForEntity("/metric/load", req, Map.class);
        assertThat(resp.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    @DisplayName("GET /product/{id}: 404 при отсутствующем id")
    void getProductReturns404WhenMissing() {
        assertThat(rest.getForEntity("/product/99999999", Map.class).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    @DisplayName("GET /environment/{id}: 404 при отсутствующем id")
    void getEnvironmentReturns404WhenMissing() {
        assertThat(rest.getForEntity("/environment/99999999", Map.class).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    @DisplayName("GET /metric-catalog/{id}: в ответе есть chart_label (подпись группы графика)")
    void getMetricCatalogIncludesChartLabel() {
        int id =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE code='CPU_USAGE' AND infra_type='okd_container' LIMIT 1",
                        Integer.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> body = rest.getForEntity("/metric-catalog/" + id, Map.class).getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("chart_label"))
                .as("chart_label совпадает с name, если в БД не задано отдельно")
                .isEqualTo(body.get("name"));
    }

    @Test
    @DisplayName("GET /metric-catalog/{id}: 404 при отсутствующем id")
    void getMetricCatalogReturns404WhenMissing() {
        assertThat(rest.getForEntity("/metric-catalog/99999999", Map.class).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    @DisplayName("PUT /metric-catalog/{id}: 400 если metric_coeff < 1")
    void putMetricCatalogRejectsInvalidMetricCoeff() {
        int id =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE code='CPU_USAGE' AND infra_type='okd_container' LIMIT 1",
                        Integer.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> body = rest.getForEntity("/metric-catalog/" + id, Map.class).getBody();
        assertThat(body).isNotNull();
        body.put("metric_coeff", 0);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<Map> resp =
                rest.exchange(
                        "/metric-catalog/" + id, HttpMethod.PUT, new HttpEntity<>(body, headers), Map.class);
        assertThat(resp.getStatusCode().value()).isEqualTo(400);
    }

    @Test
    @DisplayName("Сиды: RAM_USAGE в каталоге с metric_coeff из сидов (байты → МиБ)")
    void seedRamUsageHasByteToMibCoeff() {
        int c =
                jdbc.queryForObject(
                        "SELECT metric_coeff FROM metric_catalog WHERE code='RAM_USAGE' AND infra_type='okd_container'",
                        Integer.class);
        assertThat(c).isEqualTo(1024 * 1024);
        int cpu =
                jdbc.queryForObject(
                        "SELECT metric_coeff FROM metric_catalog WHERE code='CPU_USAGE' AND infra_type='okd_container'",
                        Integer.class);
        assertThat(cpu).isEqualTo(1);
    }

    @Test
    @DisplayName("PUT /recommendation-rules/{id}: 404 при отсутствующем id")
    void putRecommendationRuleReturns404WhenMissing() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<Map> resp =
                rest.exchange(
                        "/recommendation-rules/99999999",
                        HttpMethod.PUT,
                        new HttpEntity<>(Map.of("name", "x"), headers),
                        Map.class);
        assertThat(resp.getStatusCode().value()).isEqualTo(404);
    }

    private record ProductEnvIds(int productId, int environmentId) {}

    private record OkdPodIds(int okdId, int serviceId) {}

    private record OkdPodMoveCtx(int devPodId, int testOkdId, int serviceId) {}
}


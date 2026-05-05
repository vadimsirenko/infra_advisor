package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Contract tests for filter/query-param combinations that are used by the UI.
 *
 * <p>Focus: snake_case vs camelCase params, optional filters, and combinations. These tests ensure
 * endpoints keep accepting "empty" values where UI sends them, and that filters actually narrow
 * results.
 */
public class FiltersCombinationsIT extends PostgresIntegrationTestBase {

    @Autowired private TestRestTemplate rest;
    @Autowired private JdbcTemplate jdbc;

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName("/service: поддерживает product/environment фильтры (snake/camel) и пустые значения")
    void serviceFiltersAndCombinationsWork() throws Exception {
        Integer productId = jdbc.queryForObject("SELECT id FROM product WHERE code='SNP' LIMIT 1", Integer.class);
        Integer devEnvId = jdbc.queryForObject("SELECT id FROM environment WHERE code='dev' LIMIT 1", Integer.class);
        Integer testEnvId = jdbc.queryForObject("SELECT id FROM environment WHERE code='test' LIMIT 1", Integer.class);
        assertThat(productId).isNotNull();
        assertThat(devEnvId).isNotNull();
        assertThat(testEnvId).isNotNull();

        // Baseline: empty query params shouldn't produce 400 (UI sends `environment_id=` etc)
        ResponseEntity<String> empty =
                rest.getForEntity("/service/?product_id=&environment_id=&infra_type=", String.class);
        assertThat(empty.getStatusCode().is2xxSuccessful()).isTrue();
        JsonNode emptyJson = mapper.readTree(empty.getBody());
        assertThat(emptyJson.isArray()).isTrue();

        // Filter by product+env: should return non-empty for dev seed.
        String camel =
                UriComponentsBuilder.fromPath("/service")
                        .queryParam("productId", productId)
                        .queryParam("environmentId", devEnvId)
                        .toUriString();
        JsonNode camelRows = mapper.readTree(rest.getForEntity(camel, String.class).getBody());
        assertThat(camelRows.isArray()).isTrue();
        assertThat(camelRows.size()).as("dev seed must contain services via okd_pod").isGreaterThan(0);

        String snake =
                UriComponentsBuilder.fromPath("/service")
                        .queryParam("product_id", productId)
                        .queryParam("environment_id", devEnvId)
                        .toUriString();
        JsonNode snakeRows = mapper.readTree(rest.getForEntity(snake, String.class).getBody());
        assertThat(snakeRows.size()).as("snake_case params should behave same as camelCase").isGreaterThan(0);

        // Test env has no okd_pod mappings in seed => zero services via OKD chain.
        String testEnv =
                UriComponentsBuilder.fromPath("/service")
                        .queryParam("product_id", productId)
                        .queryParam("environment_id", testEnvId)
                        .toUriString();
        JsonNode testEnvRows = mapper.readTree(rest.getForEntity(testEnv, String.class).getBody());
        assertThat(testEnvRows.isArray()).isTrue();
        assertThat(testEnvRows.size()).as("test env has no okd_pod mappings in seed").isEqualTo(0);
    }

    @Test
    @DisplayName("/okd: фильтры product/environment (snake/camel) сужают выборку")
    void okdFiltersNarrowResults() throws Exception {
        Integer productId = jdbc.queryForObject("SELECT id FROM product WHERE code='SNP' LIMIT 1", Integer.class);
        Integer devEnvId = jdbc.queryForObject("SELECT id FROM environment WHERE code='dev' LIMIT 1", Integer.class);
        Integer testEnvId = jdbc.queryForObject("SELECT id FROM environment WHERE code='test' LIMIT 1", Integer.class);
        assertThat(productId).isNotNull();
        assertThat(devEnvId).isNotNull();
        assertThat(testEnvId).isNotNull();

        JsonNode all = mapper.readTree(rest.getForEntity("/okd", String.class).getBody());
        assertThat(all.isArray()).isTrue();
        assertThat(all.size()).as("seed creates OKD for dev + test").isGreaterThanOrEqualTo(2);

        String devOnlySnake =
                UriComponentsBuilder.fromPath("/okd")
                        .queryParam("product_id", productId)
                        .queryParam("environment_id", devEnvId)
                        .toUriString();
        JsonNode dev = mapper.readTree(rest.getForEntity(devOnlySnake, String.class).getBody());
        assertThat(dev.isArray()).isTrue();
        assertThat(dev.size()).as("dev should have 1 okd row").isEqualTo(1);

        String testOnlyCamel =
                UriComponentsBuilder.fromPath("/okd")
                        .queryParam("productId", productId)
                        .queryParam("environmentId", testEnvId)
                        .toUriString();
        JsonNode test = mapper.readTree(rest.getForEntity(testOnlyCamel, String.class).getBody());
        assertThat(test.isArray()).isTrue();
        assertThat(test.size()).as("test should have 1 okd row").isEqualTo(1);

        assertThat(all.size()).as("unfiltered list should be wider than env filtered").isGreaterThan(dev.size());
    }

    @Test
    @DisplayName("/product-env-config: фильтры pid/eid и комбинации работают (включая limit)")
    void productEnvConfigFiltersWork() throws Exception {
        Integer productId = jdbc.queryForObject("SELECT id FROM product WHERE code='SNP' LIMIT 1", Integer.class);
        Integer devEnvId = jdbc.queryForObject("SELECT id FROM environment WHERE code='dev' LIMIT 1", Integer.class);
        Integer testEnvId = jdbc.queryForObject("SELECT id FROM environment WHERE code='test' LIMIT 1", Integer.class);
        assertThat(productId).isNotNull();
        assertThat(devEnvId).isNotNull();
        assertThat(testEnvId).isNotNull();

        JsonNode all = mapper.readTree(rest.getForEntity("/product-env-config?limit=500", String.class).getBody());
        assertThat(all.isArray()).isTrue();
        assertThat(all.size()).as("seed should create at least dev+test PEC").isGreaterThanOrEqualTo(2);

        String byPid =
                UriComponentsBuilder.fromPath("/product-env-config")
                        .queryParam("product_id", productId)
                        .queryParam("limit", 500)
                        .toUriString();
        JsonNode pidRows = mapper.readTree(rest.getForEntity(byPid, String.class).getBody());
        assertThat(pidRows.isArray()).isTrue();
        assertThat(pidRows.size()).isGreaterThanOrEqualTo(2);

        String byEid =
                UriComponentsBuilder.fromPath("/product-env-config")
                        .queryParam("environment_id", devEnvId)
                        .queryParam("limit", 500)
                        .toUriString();
        JsonNode devRows = mapper.readTree(rest.getForEntity(byEid, String.class).getBody());
        assertThat(devRows.isArray()).isTrue();
        assertThat(devRows.size()).as("dev env should have exactly one PEC for SNP").isEqualTo(1);

        String byBothCamel =
                UriComponentsBuilder.fromPath("/product-env-config")
                        .queryParam("productId", productId)
                        .queryParam("environmentId", testEnvId)
                        .queryParam("limit", 500)
                        .toUriString();
        JsonNode both = mapper.readTree(rest.getForEntity(byBothCamel, String.class).getBody());
        assertThat(both.isArray()).isTrue();
        assertThat(both.size()).as("pid+eid filter should narrow to single row").isEqualTo(1);
    }

    @Test
    @DisplayName("/collect-target/resolve: комбинации параметров okd/vm (snake/camel) работают")
    void collectTargetResolveFiltersWork() throws Exception {
        Integer okdId = jdbc.queryForObject("SELECT id FROM okd ORDER BY id LIMIT 1", Integer.class);
        Integer vmId = jdbc.queryForObject("SELECT id FROM virtual_machine ORDER BY id LIMIT 1", Integer.class);
        assertThat(okdId).isNotNull();
        assertThat(vmId).isNotNull();

        String okdSnake =
                UriComponentsBuilder.fromPath("/collect-target/resolve")
                        .queryParam("infra_type", "okd")
                        .queryParam("okd_id", okdId)
                        .toUriString();
        JsonNode okd = mapper.readTree(rest.getForEntity(okdSnake, String.class).getBody());
        assertThat(okd.path("collect_target_id").isInt()).isTrue();
        assertThat(okd.path("collect_target_id").asInt()).isGreaterThan(0);

        String vmCamel =
                UriComponentsBuilder.fromPath("/collect-target/resolve")
                        .queryParam("infraType", "vm")
                        .queryParam("virtualMachineId", vmId)
                        .toUriString();
        JsonNode vm = mapper.readTree(rest.getForEntity(vmCamel, String.class).getBody());
        assertThat(vm.path("collect_target_id").isInt()).isTrue();
        assertThat(vm.path("collect_target_id").asInt()).isGreaterThan(0);
    }

    @Test
    @DisplayName("/metric: фильтры service/collect_target/metric + snake/camel параметры + paging работают")
    void metricListFiltersAndCombinationsWork() throws Exception {
        Integer serviceId = jdbc.queryForObject("SELECT id FROM container ORDER BY id LIMIT 1", Integer.class);
        Integer ctId =
                jdbc.queryForObject(
                        "SELECT id FROM collect_target WHERE infra_type='okd_container' ORDER BY id LIMIT 1",
                        Integer.class);
        Integer metricId =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE infra_type='okd_container' AND code='CPU_USAGE' LIMIT 1",
                        Integer.class);
        assertThat(serviceId).isNotNull();
        assertThat(ctId).isNotNull();
        assertThat(metricId).isNotNull();

        LocalDate to = LocalDate.now();
        LocalDate from = to.minusDays(7);
        String fromTs = from + "T00:00:00Z";
        String toTs = to + "T23:59:59Z";

        // 1) collect_target_id filter (snake) should return some points
        String byCt =
                UriComponentsBuilder.fromPath("/metric")
                        .queryParam("collect_target_id", ctId)
                        .queryParam("metric_id", metricId)
                        .queryParam("from_ts", fromTs)
                        .queryParam("to_ts", toTs)
                        .queryParam("page", 0)
                        .queryParam("size", 200)
                        .toUriString();
        JsonNode ctRows = mapper.readTree(rest.getForEntity(byCt, String.class).getBody());
        assertThat(ctRows.isArray()).isTrue();
        assertThat(ctRows.size()).as("seed generates metrics for last 30 days").isGreaterThan(0);

        // 2) serviceId (camel) should also work (may include multiple collect_targets)
        String byService =
                UriComponentsBuilder.fromPath("/metric")
                        .queryParam("serviceId", serviceId)
                        .queryParam("metricId", metricId)
                        .queryParam("fromTs", fromTs)
                        .queryParam("toTs", toTs)
                        .queryParam("page", 0)
                        .queryParam("size", 200)
                        .toUriString();
        JsonNode svcRows = mapper.readTree(rest.getForEntity(byService, String.class).getBody());
        assertThat(svcRows.isArray()).isTrue();
        assertThat(svcRows.size()).isGreaterThanOrEqualTo(ctRows.size());

        // 3) When both service_id and collect_target_id are passed, collect_target_id must take precedence.
        String both =
                UriComponentsBuilder.fromPath("/metric")
                        .queryParam("service_id", serviceId)
                        .queryParam("collect_target_id", ctId)
                        .queryParam("metric_id", metricId)
                        .queryParam("from_ts", fromTs)
                        .queryParam("to_ts", toTs)
                        .queryParam("page", 0)
                        .queryParam("size", 200)
                        .toUriString();
        JsonNode bothRows = mapper.readTree(rest.getForEntity(both, String.class).getBody());
        assertThat(bothRows.isArray()).isTrue();
        assertThat(bothRows.size()).isEqualTo(ctRows.size());
    }

    @Test
    @DisplayName("/service/{id}/metrics: фильтр catalogInfraType отрабатывает (null vs okd_container)")
    void serviceMetricsCatalogInfraTypeFilterWorks() throws Exception {
        Integer serviceId = jdbc.queryForObject("SELECT id FROM container ORDER BY id LIMIT 1", Integer.class);
        assertThat(serviceId).isNotNull();

        String base = "/service/" + serviceId + "/metrics";
        JsonNode all = mapper.readTree(rest.getForEntity(base, String.class).getBody());
        assertThat(all.isArray()).isTrue();

        String filtered =
                UriComponentsBuilder.fromPath(base).queryParam("catalogInfraType", "okd_container").toUriString();
        JsonNode okdOnly = mapper.readTree(rest.getForEntity(filtered, String.class).getBody());
        assertThat(okdOnly.isArray()).isTrue();

        // Filtered list should not be wider than unfiltered.
        assertThat(okdOnly.size()).isLessThanOrEqualTo(all.size());
    }

    @Test
    @DisplayName("/virtual-machine: фильтры product/environment (snake/camel), как в UI-справочниках")
    void virtualMachineFiltersNarrowResults() throws Exception {
        Integer productId = jdbc.queryForObject("SELECT id FROM product WHERE code='SNP' LIMIT 1", Integer.class);
        Integer devEnvId = jdbc.queryForObject("SELECT id FROM environment WHERE code='dev' LIMIT 1", Integer.class);
        Integer testEnvId = jdbc.queryForObject("SELECT id FROM environment WHERE code='test' LIMIT 1", Integer.class);
        assertThat(productId).isNotNull();
        assertThat(devEnvId).isNotNull();
        assertThat(testEnvId).isNotNull();

        JsonNode all = mapper.readTree(rest.getForEntity("/virtual-machine", String.class).getBody());
        assertThat(all.isArray()).isTrue();
        assertThat(all.size()).as("seed: VM для dev и test").isGreaterThanOrEqualTo(2);

        String devSnake =
                UriComponentsBuilder.fromPath("/virtual-machine")
                        .queryParam("product_id", productId)
                        .queryParam("environment_id", devEnvId)
                        .toUriString();
        JsonNode dev = mapper.readTree(rest.getForEntity(devSnake, String.class).getBody());
        assertThat(dev.isArray()).isTrue();
        assertThat(dev.size()).isEqualTo(1);

        String testCamel =
                UriComponentsBuilder.fromPath("/virtual-machine")
                        .queryParam("productId", productId)
                        .queryParam("environmentId", testEnvId)
                        .toUriString();
        JsonNode test = mapper.readTree(rest.getForEntity(testCamel, String.class).getBody());
        assertThat(test.isArray()).isTrue();
        assertThat(test.size()).isEqualTo(1);

        assertThat(all.size()).isGreaterThan(dev.size());
    }

    @Test
    @DisplayName("/collect-config: service_id (snake) и serviceId (camel) сужают список; limit как в UI")
    void collectConfigServiceIdAndLimitWork() throws Exception {
        Integer serviceId = jdbc.queryForObject("SELECT id FROM container ORDER BY id LIMIT 1", Integer.class);
        assertThat(serviceId).isNotNull();

        JsonNode wide = mapper.readTree(rest.getForEntity("/collect-config?limit=5000", String.class).getBody());
        assertThat(wide.isArray()).isTrue();
        assertThat(wide.size()).as("в сиде есть конфиги по контейнерам").isGreaterThan(0);

        String bySnake =
                UriComponentsBuilder.fromPath("/collect-config")
                        .queryParam("service_id", serviceId)
                        .queryParam("limit", 500)
                        .toUriString();
        JsonNode snakeRows = mapper.readTree(rest.getForEntity(bySnake, String.class).getBody());
        assertThat(snakeRows.isArray()).isTrue();
        assertThat(snakeRows.size()).isGreaterThan(0);
        assertThat(snakeRows.size()).isLessThan(wide.size());

        String byCamel =
                UriComponentsBuilder.fromPath("/collect-config")
                        .queryParam("serviceId", serviceId)
                        .queryParam("limit", 500)
                        .toUriString();
        JsonNode camelRows = mapper.readTree(rest.getForEntity(byCamel, String.class).getBody());
        assertThat(camelRows.size()).as("camelCase и snake_case для одного сервиса дают один объём").isEqualTo(snakeRows.size());
    }

    @Test
    @DisplayName("/dict/*, /metric-catalog и /recommendation-rules — эндпоинты настроек UI (2xx, структура JSON)")
    void uiSettingsDictCatalogAndRulesEndpointsWork() throws Exception {
        // app.js: самопроверка и страницы настроек дергают эти пути без «хитрых» query (кроме limit у каталога).
        ResponseEntity<String> infraResp = rest.getForEntity("/dict/infra-types", String.class);
        assertThat(infraResp.getStatusCode().is2xxSuccessful()).isTrue();
        JsonNode infra = mapper.readTree(infraResp.getBody());
        assertThat(infra.isArray()).isTrue();
        assertThat(infra.size()).as("справочник infra_type из Flyway (V2)").isGreaterThan(0);
        assertThat(infra.get(0).path("code").asText()).isNotBlank();

        JsonNode handlers = mapper.readTree(rest.getForEntity("/dict/handler-types", String.class).getBody());
        assertThat(handlers.isArray()).isTrue();
        assertThat(handlers.size()).isGreaterThan(0);

        JsonNode policies = mapper.readTree(rest.getForEntity("/dict/aggregation-policies", String.class).getBody());
        assertThat(policies.isArray()).isTrue();
        assertThat(policies.size()).isGreaterThan(0);

        JsonNode catalogWide = mapper.readTree(rest.getForEntity("/metric-catalog/?limit=5000", String.class).getBody());
        assertThat(catalogWide.isArray()).isTrue();
        assertThat(catalogWide.size()).as("в сиде есть строки metric_catalog").isGreaterThan(0);
        assertThat(catalogWide.get(0).path("metric_coeff").asInt()).as("metric_coeff в API каталога").isGreaterThanOrEqualTo(1);

        JsonNode catalogNarrow = mapper.readTree(rest.getForEntity("/metric-catalog/?limit=50", String.class).getBody());
        assertThat(catalogNarrow.isArray()).isTrue();
        assertThat(catalogNarrow.size()).isLessThanOrEqualTo(50);
        assertThat(catalogNarrow.size()).isLessThanOrEqualTo(catalogWide.size());

        JsonNode rules = mapper.readTree(rest.getForEntity("/recommendation-rules", String.class).getBody());
        assertThat(rules.isArray()).isTrue();
        assertThat(rules.size()).as("в миграциях Flyway есть recommendation_rule").isGreaterThan(0);
        assertThat(rules.get(0).path("name").asText()).isNotBlank();
        // В application.yml задан jackson.property-naming-strategy: SNAKE_CASE
        assertThat(rules.get(0).path("infra_type").asText()).isNotBlank();
    }

    @Test
    @DisplayName("/service: ветка infra_type=keycloak (самопроверка UI) — 2xx и массив без 400")
    void serviceKeycloakInfraTypeBranchDoesNotBreak() throws Exception {
        ResponseEntity<String> resp = rest.getForEntity("/service/?infra_type=keycloak", String.class);
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();
        JsonNode rows = mapper.readTree(resp.getBody());
        assertThat(rows.isArray()).isTrue();
        // В тестовом сиде может не быть контейнеров с keycloak collect config — главное, контракт стабилен.
        for (JsonNode row : rows) {
            assertThat(row.path("infra_type").asText()).isEqualTo("keycloak");
        }
    }
}


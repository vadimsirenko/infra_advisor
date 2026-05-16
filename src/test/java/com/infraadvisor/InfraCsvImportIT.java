package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.dto.ApiDtos.CollectorTaskRow;
import com.infraadvisor.service.CollectorTasksService;
import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

/**
 * Импорт CSV инфраструктуры: группировка по продуктам и контурам, валидация контуров, дубликаты в файле.
 */
public class InfraCsvImportIT extends PostgresIntegrationTestBase {

    @Autowired private TestRestTemplate rest;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private CollectorTasksService collectorTasksService;

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName(
            "Импорт OKD+VM на одном PEC: продукт, окружение, okd, virtual_machine, collect_target, конфиги метрик и связи с каталогом")
    void import_okdAndVmOnSamePec_allTablesAndForeignKeys() throws Exception {
        int expectedOkdPrometheusRows =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*)::int FROM metric_catalog
                        WHERE infra_type = 'okd'
                          AND handler_type = 'prometheus'
                          AND code <> 'FIND_CONTAINERS'
                        """,
                        Integer.class);
        int expectedVmPrometheusRows =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*)::int FROM metric_catalog
                        WHERE infra_type = 'vm' AND handler_type = 'prometheus'
                        """,
                        Integer.class);
        assertThat(expectedOkdPrometheusRows).isPositive();
        assertThat(expectedVmPrometheusRows).isPositive();

        final String productCode = "CSVIMP_RELCHK";
        String csv =
                "product_code;product_name;kontur;type;name\n"
                        + productCode
                        + ";Проверка связей;dev;OKD;ns-relchk-dev\n"
                        + productCode
                        + ";Проверка связей;dev;VM;vm-relchk-host1\n";

        ResponseEntity<String> resp = postCsv(csv.getBytes(StandardCharsets.UTF_8));
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();
        JsonNode n = mapper.readTree(resp.getBody());
        assertThat(n.get("created_products").asInt()).as("новый продукт в файле").isEqualTo(1);
        assertThat(n.get("created_pec").asInt()).as("один PEC на пару продукт+контур").isEqualTo(1);
        assertThat(n.get("created_okd").asInt()).isEqualTo(1);
        assertThat(n.get("created_vm").asInt()).isEqualTo(1);

        Integer productId =
                jdbc.queryForObject("SELECT id FROM product WHERE code = ?", Integer.class, productCode);
        assertThat(productId).as("строка в product").isNotNull();

        Integer envDevId =
                jdbc.queryForObject(
                        "SELECT id FROM environment WHERE lower(code) = lower('dev') ORDER BY id LIMIT 1",
                        Integer.class);

        Integer pecId =
                jdbc.queryForObject(
                        """
                        SELECT pec.id FROM product_environment pec
                        WHERE pec.product_id = ? AND pec.environment_id = ?
                        """,
                        Integer.class,
                        productId,
                        envDevId);
        assertThat(pecId).as("product_environment связывает продукт и контур из CSV").isNotNull();

        Integer okdId =
                jdbc.queryForObject(
                        "SELECT id FROM okd WHERE product_environment_id = ?", Integer.class, pecId);
        assertThat(okdId).isNotNull();
        String ns =
                jdbc.queryForObject("SELECT namespace FROM okd WHERE id = ?", String.class, okdId);
        assertThat(ns).isEqualTo("ns-relchk-dev");

        Integer vmId =
                jdbc.queryForObject(
                        """
                        SELECT v.id FROM virtual_machine v
                        WHERE v.product_environment_id = ? AND lower(v.host_name) = lower('vm-relchk-host1')
                        """,
                        Integer.class,
                        pecId);
        assertThat(vmId).as("ВМ привязана к тому же PEC, что и OKD").isNotNull();

        Integer ctOkd =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*)::int FROM collect_target
                        WHERE infra_type = 'okd' AND okd_id = ? AND container_id IS NULL AND virtual_machine_id IS NULL
                        """,
                        Integer.class,
                        okdId);
        assertThat(ctOkd).as("ровно одна цель сбора Prometheus для кластера OKD").isEqualTo(1);

        Integer ctVm =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*)::int FROM collect_target
                        WHERE infra_type = 'vm' AND virtual_machine_id = ? AND container_id IS NULL AND okd_id IS NULL
                        """,
                        Integer.class,
                        vmId);
        assertThat(ctVm).as("ровно одна цель сбора для ВМ").isEqualTo(1);

        Integer okdCfgCnt =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*)::int FROM okd_collect_config occ
                        WHERE occ.okd_id = ?
                          AND occ.handler_type = 'prometheus'
                          AND occ.enabled IS TRUE
                          AND occ.interval_sec = 3600
                        """,
                        Integer.class,
                        okdId);
        assertThat(okdCfgCnt)
                .as("число включённых Prometheus-конфигов OKD совпадает с отбором из metric_catalog при init")
                .isEqualTo(expectedOkdPrometheusRows);

        Integer vmCfgCnt =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*)::int FROM virtual_machine_collect_config vcc
                        WHERE vcc.virtual_machine_id = ?
                          AND vcc.handler_type = 'prometheus'
                          AND vcc.enabled IS TRUE
                          AND vcc.interval_sec = 3600
                        """,
                        Integer.class,
                        vmId);
        assertThat(vmCfgCnt)
                .as("число включённых Prometheus-конфигов VM совпадает с каталогом")
                .isEqualTo(expectedVmPrometheusRows);

        Integer orphanOkdCfg =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*)::int FROM okd_collect_config occ
                        LEFT JOIN metric_catalog mc ON mc.id = occ.metric_id
                        WHERE occ.okd_id = ? AND mc.id IS NULL
                        """,
                        Integer.class,
                        okdId);
        assertThat(orphanOkdCfg).as("у конфигов OKD каждый metric_id есть в metric_catalog").isZero();

        Integer orphanVmCfg =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*)::int FROM virtual_machine_collect_config vcc
                        LEFT JOIN metric_catalog mc ON mc.id = vcc.metric_id
                        WHERE vcc.virtual_machine_id = ? AND mc.id IS NULL
                        """,
                        Integer.class,
                        vmId);
        assertThat(orphanVmCfg).as("у конфигов VM каждый metric_id есть в metric_catalog").isZero();

        Integer vmWrongPec =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*)::int FROM virtual_machine v
                        WHERE v.id = ? AND v.product_environment_id <> ?
                        """,
                        Integer.class,
                        vmId,
                        pecId);
        assertThat(vmWrongPec).as("ВМ не отвязана от PEC из импорта").isZero();

        Integer okdWrongPec =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*)::int FROM okd o
                        WHERE o.id = ? AND o.product_environment_id <> ?
                        """,
                        Integer.class,
                        okdId,
                        pecId);
        assertThat(okdWrongPec).as("OKD не отвязан от PEC из импорта").isZero();
    }

    @Test
    @DisplayName("Много строк: OKD и VM попадают в нужные product_id + environment_id")
    void manyRows_groupedByProductAndContour() throws Exception {
        byte[] bytes = new ClassPathResource("infra/import_many.csv").getInputStream().readAllBytes();
        ResponseEntity<String> resp = postCsv(bytes);
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();
        JsonNode n = mapper.readTree(resp.getBody());
        assertThat(n.get("rows_total").asInt()).isGreaterThan(10);
        assertThat(n.get("created_products").asInt()).isGreaterThan(0);

        List<Map<String, Object>> okdGroups =
                jdbc.queryForList(
                        """
                        SELECT p.code AS product_code, e.code AS kontur, o.namespace
                        FROM okd o
                        JOIN product_environment pec ON pec.id = o.product_environment_id
                        JOIN product p ON p.id = pec.product_id
                        JOIN environment e ON e.id = pec.environment_id
                        WHERE p.code LIKE 'CSVIMP_%'
                        ORDER BY p.code, e.code
                        """);
        assertThat(okdGroups)
                .as("OKD: по одному namespace на пару продукт+контур из файла")
                .hasSize(6);

        assertThat(okdGroups)
                .anyMatch(
                        m ->
                                "CSVIMP_A".equals(m.get("product_code"))
                                        && "dev".equals(m.get("kontur"))
                                        && "okd-ns-a-dev".equals(m.get("namespace")));
        assertThat(okdGroups)
                .anyMatch(
                        m ->
                                "CSVIMP_B".equals(m.get("product_code"))
                                        && "test".equals(m.get("kontur"))
                                        && "okd-ns-b-test".equals(m.get("namespace")));

        List<Map<String, Object>> vmCounts =
                jdbc.queryForList(
                        """
                        SELECT p.code AS product_code, e.code AS kontur, COUNT(v.id) AS vm_cnt
                        FROM virtual_machine v
                        JOIN product_environment pec ON pec.id = v.product_environment_id
                        JOIN product p ON p.id = pec.product_id
                        JOIN environment e ON e.id = pec.environment_id
                        WHERE p.code LIKE 'CSVIMP_%'
                        GROUP BY p.code, e.code
                        ORDER BY p.code, e.code
                        """);

        assertThat(vmCounts.stream().filter(m -> "CSVIMP_A".equals(m.get("product_code")) && "dev".equals(m.get("kontur"))).findFirst()
                        .orElseThrow()
                        .get("vm_cnt"))
                .isEqualTo(2L);
        assertThat(vmCounts.stream().filter(m -> "CSVIMP_A".equals(m.get("product_code")) && "test".equals(m.get("kontur"))).findFirst()
                        .orElseThrow()
                        .get("vm_cnt"))
                .isEqualTo(2L);
        assertThat(vmCounts.stream().filter(m -> "CSVIMP_C".equals(m.get("product_code")) && "dev".equals(m.get("kontur"))).findFirst()
                        .orElseThrow()
                        .get("vm_cnt"))
                .isEqualTo(2L);

        Integer okdCfgEnabled =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*)::int FROM okd_collect_config occ
                        JOIN okd o ON o.id = occ.okd_id
                        JOIN product_environment pec ON pec.id = o.product_environment_id
                        JOIN product p ON p.id = pec.product_id
                        WHERE p.code LIKE 'CSVIMP_%' AND occ.enabled = true
                        """,
                        Integer.class);
        assertThat(okdCfgEnabled).as("Импортированные OKD: метрики Prometheus включены по умолчанию").isPositive();

        Integer vmCfgEnabled =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*)::int FROM virtual_machine_collect_config vcc
                        JOIN virtual_machine v ON v.id = vcc.virtual_machine_id
                        JOIN product_environment pec ON pec.id = v.product_environment_id
                        JOIN product p ON p.id = pec.product_id
                        WHERE p.code LIKE 'CSVIMP_%' AND vcc.enabled = true
                        """,
                        Integer.class);
        assertThat(vmCfgEnabled).as("Импортированные ВМ: метрики Prometheus включены по умолчанию").isPositive();

        Integer sampleOkdId =
                jdbc.queryForObject(
                        """
                        SELECT o.id FROM okd o
                        JOIN product_environment pec ON pec.id = o.product_environment_id
                        JOIN product p ON p.id = pec.product_id
                        WHERE p.code LIKE 'CSVIMP_%'
                        ORDER BY o.id
                        LIMIT 1
                        """,
                        Integer.class);
        ResponseEntity<String> okdMetricsHttp =
                rest.getForEntity(
                        "/okd/" + sampleOkdId + "/metrics?catalog_infra_type=okd", String.class);
        assertThat(okdMetricsHttp.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(metricsResponseHasEnabledWithConfig(mapper.readTree(okdMetricsHttp.getBody())))
                .as("GET /okd/.../metrics после импорта: строки с включённым конфигом (не «пустой» LEFT JOIN)")
                .isTrue();
    }

    @Test
    @DisplayName("После импорта VM в плановом списке задач коллектора есть пары collect_target + metric для этой ВМ")
    void importVm_thenPrometheusTasksIncludeVmCollectTarget() throws Exception {
        String csv =
                "product_code;product_name;kontur;type;name\n"
                        + "CSVIMP_COLLECT;Коллектор;dev;VM;vm-for-collector-tasks\n";
        ResponseEntity<String> resp = postCsv(csv.getBytes(StandardCharsets.UTF_8));
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();

        Integer vmCollectTargetId =
                jdbc.queryForObject(
                        """
                        SELECT ct.id
                        FROM collect_target ct
                        JOIN virtual_machine v ON v.id = ct.virtual_machine_id
                        JOIN product_environment pec ON pec.id = v.product_environment_id
                        JOIN product p ON p.id = pec.product_id
                        WHERE p.code = 'CSVIMP_COLLECT'
                          AND v.host_name = 'vm-for-collector-tasks'
                          AND ct.infra_type = 'vm'
                        """,
                        Integer.class);
        assertThat(vmCollectTargetId).as("После импорта должна быть collect_target для ВМ").isNotNull();

        List<CollectorTaskRow> tasks = collectorTasksService.listPrometheusTasks();
        assertThat(tasks)
                .as(
                        "Тот же JOIN, что у GET /collector/tasks: vm vcc + enabled + collect_target — после импорта "
                                + "должны появиться задачи по метрикам этой ВМ")
                .anyMatch(t -> t.collectTargetId() == vmCollectTargetId && t.metricId() > 0 && t.stepSec() > 0);
    }

    @Test
    @DisplayName("Неизвестный контур: 400 и откат (новый продукт не создаётся)")
    void unknownContour_rejectedAndRollback() throws Exception {
        String csv =
                "product_code;product_name;kontur;type;name\n"
                        + "CSVIMP_FAIL;Не должен сохраниться;no_such_env_zzz;VM;host1\n";
        ResponseEntity<String> resp = postCsv(csv.getBytes(StandardCharsets.UTF_8));
        assertThat(resp.getStatusCode().value()).isEqualTo(400);

        Integer cnt =
                        jdbc.queryForObject(
                                "SELECT COUNT(*)::int FROM product WHERE code = 'CSVIMP_FAIL'", Integer.class);
        assertThat(cnt).isZero();
    }

    @Test
    @DisplayName("Дубликаты строк в файле: счётчик пропуска и одна VM в БД")
    void duplicateRowsInFile_singleVm() throws Exception {
        String csv =
                "product_code;product_name;kontur;type;name\n"
                        + "CSVIMP_DUP;Дубли;dev;VM;host-dup-unique\n"
                        + "CSVIMP_DUP;Дубли;dev;VM;host-dup-unique\n";
        ResponseEntity<String> resp = postCsv(csv.getBytes(StandardCharsets.UTF_8));
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();
        JsonNode n = mapper.readTree(resp.getBody());
        assertThat(n.get("rows_total").asInt()).isEqualTo(2);
        assertThat(n.get("rows_unique").asInt()).isEqualTo(1);
        assertThat(n.get("skipped_duplicate_in_file").asInt()).isEqualTo(1);
        assertThat(n.get("created_vm").asInt()).isEqualTo(1);

        Integer vmCnt =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*)::int FROM virtual_machine v
                        JOIN product_environment pec ON pec.id = v.product_environment_id
                        JOIN product p ON p.id = pec.product_id
                        WHERE p.code = 'CSVIMP_DUP' AND v.host_name = 'host-dup-unique'
                        """,
                        Integer.class);
        assertThat(vmCnt).isEqualTo(1);

        Integer collectTargetCnt =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*)::int FROM collect_target ct
                        JOIN virtual_machine v ON v.id = ct.virtual_machine_id
                        JOIN product_environment pec ON pec.id = v.product_environment_id
                        JOIN product p ON p.id = pec.product_id
                        WHERE p.code = 'CSVIMP_DUP' AND ct.infra_type = 'vm'
                        """,
                        Integer.class);
        assertThat(collectTargetCnt).as("После импорта VM должна быть цель сбора collect_target").isEqualTo(1);

        Integer vmCfgCnt =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*)::int FROM virtual_machine_collect_config cc
                        JOIN virtual_machine v ON v.id = cc.virtual_machine_id
                        JOIN product_environment pec ON pec.id = v.product_environment_id
                        JOIN product p ON p.id = pec.product_id
                        WHERE p.code = 'CSVIMP_DUP' AND cc.enabled = true
                        """,
                        Integer.class);
        assertThat(vmCfgCnt).as("Должны создаться включённые конфиги метрик VM для планировщика").isPositive();

        Integer vmCfgNullInterval =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*)::int FROM virtual_machine_collect_config cc
                        JOIN virtual_machine v ON v.id = cc.virtual_machine_id
                        JOIN product_environment pec ON pec.id = v.product_environment_id
                        JOIN product p ON p.id = pec.product_id
                        WHERE p.code = 'CSVIMP_DUP' AND cc.interval_sec IS NULL
                        """,
                        Integer.class);
        assertThat(vmCfgNullInterval)
                .as("У новых конфигов VM должен быть задан interval_sec (плановый сбор)")
                .isZero();

        Integer vmId =
                jdbc.queryForObject(
                        """
                        SELECT v.id FROM virtual_machine v
                        JOIN product_environment pec ON pec.id = v.product_environment_id
                        JOIN product p ON p.id = pec.product_id
                        WHERE p.code = 'CSVIMP_DUP' AND v.host_name = 'host-dup-unique'
                        """,
                        Integer.class);
        ResponseEntity<String> vmMetricsHttp =
                rest.getForEntity(
                        "/virtual-machine/" + vmId + "/metrics?catalog_infra_type=vm", String.class);
        assertThat(vmMetricsHttp.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(metricsResponseHasEnabledWithConfig(mapper.readTree(vmMetricsHttp.getBody())))
                .as("GET VM metrics (catalog_infra_type=vm): enabled + config_id из okd_vm_collect_config")
                .isTrue();
        ResponseEntity<String> vmMetricsUpper =
                rest.getForEntity(
                        "/virtual-machine/" + vmId + "/metrics?catalog_infra_type=VM", String.class);
        assertThat(vmMetricsUpper.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(metricsResponseHasEnabledWithConfig(mapper.readTree(vmMetricsUpper.getBody())))
                .as("Регистр catalog_infra_type не должен обнулять выборку (нормализация в нижний регистр)")
                .isTrue();
    }

    @Test
    @DisplayName("Импорт CSV: колонка tags — создаёт новые тэги и только добавляет к OKD/VM")
    void import_tagsColumn_createsAndAddsWithoutRemovingExisting() throws Exception {
        final String productCode = "CSVIMP_TAGS";
        String csvFirst =
                "product_code;product_name;kontur;type;name;ip;tags\n"
                        + productCode
                        + ";Тэги;dev;OKD;ns-tags-dev;;okd,extra_okd\n"
                        + productCode
                        + ";Тэги;dev;VM;vm-tags-host;;linux\n";
        assertThat(postCsv(csvFirst.getBytes(StandardCharsets.UTF_8)).getStatusCode().is2xxSuccessful())
                .isTrue();

        Integer okdId =
                jdbc.queryForObject(
                        """
                        SELECT o.id FROM okd o
                        JOIN product_environment pec ON pec.id = o.product_environment_id
                        JOIN product p ON p.id = pec.product_id
                        WHERE p.code = ? AND o.namespace = 'ns-tags-dev'
                        """,
                        Integer.class,
                        productCode);
        Integer vmId =
                jdbc.queryForObject(
                        """
                        SELECT v.id FROM virtual_machine v
                        JOIN product_environment pec ON pec.id = v.product_environment_id
                        JOIN product p ON p.id = pec.product_id
                        WHERE p.code = ? AND lower(v.host_name) = lower('vm-tags-host')
                        """,
                        Integer.class,
                        productCode);

        assertThat(tagCodesForOkd(okdId)).containsExactlyInAnyOrder("extra_okd", "okd");
        assertThat(tagCodesForVm(vmId)).containsExactly("linux");

        String csvSecond =
                "product_code;product_name;kontur;type;name;ip;tags\n"
                        + productCode
                        + ";Тэги;dev;OKD;ns-tags-dev;;okd\n"
                        + productCode
                        + ";Тэги;dev;VM;vm-tags-host;;linux,windows\n";
        assertThat(postCsv(csvSecond.getBytes(StandardCharsets.UTF_8)).getStatusCode().is2xxSuccessful())
                .isTrue();

        assertThat(tagCodesForOkd(okdId))
                .as("повторный импорт не удаляет extra_okd")
                .containsExactlyInAnyOrder("extra_okd", "okd");
        assertThat(tagCodesForVm(vmId))
                .as("добавляется новый тэг windows, linux остаётся")
                .containsExactlyInAnyOrder("linux", "windows");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*)::int FROM tag WHERE code = 'windows'", Integer.class))
                .as("несуществующий тэг создаётся при импорте")
                .isEqualTo(1);
    }

    private List<String> tagCodesForOkd(int okdId) {
        return jdbc.queryForList(
                """
                SELECT t.code FROM okd_tag ot
                JOIN tag t ON t.id = ot.tag_id
                WHERE ot.okd_id = ?
                ORDER BY t.code
                """,
                String.class,
                okdId);
    }

    private List<String> tagCodesForVm(int vmId) {
        return jdbc.queryForList(
                """
                SELECT t.code FROM virtual_machine_tag vt
                JOIN tag t ON t.id = vt.tag_id
                WHERE vt.virtual_machine_id = ?
                ORDER BY t.code
                """,
                String.class,
                vmId);
    }

    /** Хотя бы одна строка метрик с реальным конфигом: иначе в UI все переключатели «выкл» (LEFT JOIN без cc). */
    private static boolean metricsResponseHasEnabledWithConfig(JsonNode arr) {
        if (arr == null || !arr.isArray()) {
            return false;
        }
        for (JsonNode row : arr) {
            if (row.get("config_id") == null || row.get("config_id").isNull()) {
                continue;
            }
            JsonNode en = row.get("enabled");
            if (en != null && !en.isNull() && en.asBoolean()) {
                return true;
            }
        }
        return false;
    }

    private ResponseEntity<String> postCsv(byte[] csvBytes) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add(
                "file",
                new ByteArrayResource(csvBytes) {
                    @Override
                    public String getFilename() {
                        return "import.csv";
                    }
                });
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        HttpEntity<MultiValueMap<String, Object>> entity = new HttpEntity<>(body, headers);
        return rest.postForEntity("/infra/import", entity, String.class);
    }
}

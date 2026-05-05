package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.dto.MetricLoadDtos.MetricLoadRequest;
import com.infraadvisor.service.MetricLoadService;
import com.infraadvisor.service.MetricLoadService.ResolvedPrometheus;
import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Контракт {@link MetricLoadService#resolvePrometheus}: слияние шаблона каталога с {@code *_collect_config},
 * подстановка плейсхолдеров — без HTTP к Prometheus и без записи в {@code metrics}.
 */
public class MetricTemplateResolveIT extends PostgresIntegrationTestBase {

    @Autowired private MetricLoadService metricLoadService;
    @Autowired private JdbcTemplate jdbc;

    private static final String BFF_DEV_CTX =
            """
            SELECT ct.id AS ct_id,
                   o.id AS okd_id,
                   o.namespace AS ns,
                   c.id AS container_id,
                   c.code AS container_code
            FROM collect_target ct
            JOIN container c ON c.id = ct.container_id
            JOIN okd o ON o.id = ct.okd_id
            JOIN product_environment pec ON pec.id = o.product_environment_id
            JOIN environment e ON e.id = pec.environment_id
            WHERE ct.infra_type = 'okd_container' AND c.code = 'bff' AND e.code = 'dev'
            LIMIT 1
            """;

    private static MetricLoadRequest baseRequest(int metricId, int collectTargetId) {
        return new MetricLoadRequest(
                metricId,
                collectTargetId,
                null,
                null,
                null,
                null,
                "2026-01-01T00:00:00Z",
                "2026-01-01T01:00:00Z",
                60);
    }

    @Test
    @DisplayName("resolvePrometheus: okd_container — в query подставляются namespace и container")
    void resolveOkdContainerSubstitutesNamespaceAndContainer() {
        int metricId =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE code = 'CPU_USAGE' AND infra_type = 'okd_container'",
                        Integer.class);
        OkdContainerCtx row = jdbc.queryForObject(BFF_DEV_CTX, (rs, i) -> okdRow(rs));

        ResolvedPrometheus rp = metricLoadService.resolvePrometheus(baseRequest(metricId, row.collectTargetId()));

        assertThat(rp.query()).contains(row.namespace());
        assertThat(rp.query()).contains("container=\"" + row.containerCode() + "\"");
        assertThat(rp.query()).doesNotContain("{namespace}");
        assertThat(rp.query()).doesNotContain("{container}");
    }

    @Test
    @DisplayName("resolvePrometheus: okd_container по infra_type + container_id + okd_id (без collect_target_id)")
    void resolveOkdContainerByInfraTypeAndIds() {
        int metricId =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE code = 'CPU_USAGE' AND infra_type = 'okd_container'",
                        Integer.class);
        OkdContainerCtx row = jdbc.queryForObject(BFF_DEV_CTX, (rs, i) -> okdRow(rs));

        MetricLoadRequest req =
                new MetricLoadRequest(
                        metricId,
                        null,
                        "okd_container",
                        row.containerId(),
                        null,
                        row.okdId(),
                        "2026-01-01T00:00:00Z",
                        "2026-01-01T01:00:00Z",
                        60);

        ResolvedPrometheus rp = metricLoadService.resolvePrometheus(req);

        assertThat(rp.collectTarget().getId()).isEqualTo(row.collectTargetId());
        assertThat(rp.query()).contains(row.namespace());
        assertThat(rp.query()).contains("container=\"" + row.containerCode() + "\"");
    }

    @Test
    @DisplayName("resolvePrometheus: vm — в query подставляются hostname и порт node exporter")
    void resolveVmSubstitutesHostnameAndExporterPort() {
        int metricId =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE code = 'VM_LOAD5' AND infra_type = 'vm'",
                        Integer.class);
        VmCtx row =
                jdbc.queryForObject(
                        """
                        SELECT ct.id AS ct_id,
                               vm.id AS vm_id,
                               COALESCE(NULLIF(TRIM(vm.host_name), ''), NULLIF(TRIM(vm.ip), ''), '') AS host
                        FROM collect_target ct
                        JOIN virtual_machine vm ON vm.id = ct.virtual_machine_id
                        JOIN product_environment pec ON pec.id = vm.product_environment_id
                        JOIN environment e ON e.id = pec.environment_id
                        WHERE ct.infra_type = 'vm' AND e.code = 'dev'
                        LIMIT 1
                        """,
                        (rs, i) -> new VmCtx(rs.getInt("ct_id"), rs.getInt("vm_id"), rs.getString("host")));

        assertThat(row.host()).isNotBlank();

        ResolvedPrometheus rp = metricLoadService.resolvePrometheus(baseRequest(metricId, row.collectTargetId()));

        assertThat(rp.query()).contains(row.host() + ":9100");
        assertThat(rp.query()).doesNotContain("{hostname}");
        assertThat(rp.query()).doesNotContain("{node-exporter-port}");
    }

    @Test
    @DisplayName("resolvePrometheus: vm по infra_type + virtual_machine_id (без collect_target_id)")
    void resolveVmByInfraTypeAndVirtualMachineId() {
        int metricId =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE code = 'VM_LOAD5' AND infra_type = 'vm'",
                        Integer.class);
        VmCtx row =
                jdbc.queryForObject(
                        """
                        SELECT ct.id AS ct_id,
                               vm.id AS vm_id,
                               COALESCE(NULLIF(TRIM(vm.host_name), ''), NULLIF(TRIM(vm.ip), ''), '') AS host
                        FROM collect_target ct
                        JOIN virtual_machine vm ON vm.id = ct.virtual_machine_id
                        JOIN product_environment pec ON pec.id = vm.product_environment_id
                        JOIN environment e ON e.id = pec.environment_id
                        WHERE ct.infra_type = 'vm' AND e.code = 'dev'
                        LIMIT 1
                        """,
                        (rs, i) -> new VmCtx(rs.getInt("ct_id"), rs.getInt("vm_id"), rs.getString("host")));

        MetricLoadRequest req =
                new MetricLoadRequest(
                        metricId,
                        null,
                        "vm",
                        null,
                        row.virtualMachineId(),
                        null,
                        "2026-01-01T00:00:00Z",
                        "2026-01-01T01:00:00Z",
                        60);

        ResolvedPrometheus rp = metricLoadService.resolvePrometheus(req);

        assertThat(rp.collectTarget().getId()).isEqualTo(row.collectTargetId());
        assertThat(rp.query()).contains(row.host() + ":9100");
    }

    @Test
    @DisplayName("resolvePrometheus: okd (namespace) по infra_type + okd_id — только {namespace}")
    void resolveOkdNamespaceByInfraTypeAndOkdId() {
        int metricId =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE code = 'NS_QUOTA_MEM_HARD' AND infra_type = 'okd'",
                        Integer.class);
        OkdNsCtx row =
                jdbc.queryForObject(
                        """
                        SELECT ct.id AS ct_id, o.id AS okd_id, o.namespace AS ns
                        FROM collect_target ct
                        JOIN okd o ON o.id = ct.okd_id
                        JOIN product_environment pec ON pec.id = o.product_environment_id
                        JOIN product p ON p.id = pec.product_id
                        JOIN environment e ON e.id = pec.environment_id
                        WHERE ct.infra_type = 'okd' AND p.code = 'SNP' AND e.code = 'dev'
                        LIMIT 1
                        """,
                        (rs, i) -> new OkdNsCtx(rs.getInt("ct_id"), rs.getInt("okd_id"), rs.getString("ns")));

        MetricLoadRequest req =
                new MetricLoadRequest(
                        metricId,
                        null,
                        "okd",
                        null,
                        null,
                        row.okdId(),
                        "2026-01-01T00:00:00Z",
                        "2026-01-01T01:00:00Z",
                        60);

        ResolvedPrometheus rp = metricLoadService.resolvePrometheus(req);

        assertThat(rp.collectTarget().getId()).isEqualTo(row.collectTargetId());
        assertThat(rp.query()).contains(row.namespace());
        assertThat(rp.query()).doesNotContain("{namespace}");
    }

    @Test
    @DisplayName("resolvePrometheus: request_data из container_collect_config перекрывает query из каталога")
    void resolveMergesContainerCollectConfigOverride() {
        int metricId =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE code = 'CPU_USAGE' AND infra_type = 'okd_container'",
                        Integer.class);
        OkdContainerCtx row = jdbc.queryForObject(BFF_DEV_CTX, (rs, i) -> okdRow(rs));

        String marker = "custom_metric_load_resolve_marker_" + System.nanoTime();
        List<String> cells =
                jdbc.query(
                        "SELECT request_data::text FROM container_collect_config WHERE metric_id = ? AND container_id = ?",
                        (rs, i) -> rs.getString(1),
                        metricId,
                        row.containerId());
        assertThat(cells)
                .as("В сиде должен быть container_collect_config для bff + CPU_USAGE")
                .hasSize(1);
        String original = cells.get(0);

        try {
            jdbc.update(
                    """
                    UPDATE container_collect_config
                    SET request_data = ?::jsonb
                    WHERE metric_id = ? AND container_id = ?
                    """,
                    "{\"query\":\"" + marker + "\"}",
                    metricId,
                    row.containerId());

            ResolvedPrometheus rp =
                    metricLoadService.resolvePrometheus(baseRequest(metricId, row.collectTargetId()));

            assertThat(rp.query()).contains(marker);
        } finally {
            if (original == null || original.isBlank()) {
                jdbc.update(
                        "UPDATE container_collect_config SET request_data = NULL WHERE metric_id = ? AND container_id = ?",
                        metricId,
                        row.containerId());
            } else {
                jdbc.update(
                        """
                        UPDATE container_collect_config
                        SET request_data = ?::jsonb
                        WHERE metric_id = ? AND container_id = ?
                        """,
                        original,
                        metricId,
                        row.containerId());
            }
        }
    }

    private static OkdContainerCtx okdRow(ResultSet rs) throws SQLException {
        return new OkdContainerCtx(
                rs.getInt("ct_id"),
                rs.getInt("okd_id"),
                rs.getString("ns"),
                rs.getInt("container_id"),
                rs.getString("container_code"));
    }

    private record OkdContainerCtx(int collectTargetId, int okdId, String namespace, int containerId, String containerCode) {}

    private record VmCtx(int collectTargetId, int virtualMachineId, String host) {}

    private record OkdNsCtx(int collectTargetId, int okdId, String namespace) {}
}

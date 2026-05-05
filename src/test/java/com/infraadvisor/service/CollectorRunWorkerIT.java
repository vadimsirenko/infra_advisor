package com.infraadvisor.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import com.infraadvisor.dto.MetricLoadDtos.MetricLoadRequest;
import com.infraadvisor.dto.MetricLoadDtos.MetricLoadResult;
import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Integration tests for collector queue worker (collector_run_log / collector_run_errors).
 *
 * <p>This closes coverage gap from Tests.md §4.2 (collector queue).
 */
@SpringBootTest(
        properties = {
            "collector.run-worker.enabled=true",
            "spring.task.scheduling.enabled=false",
            "infra-advisor.security.basic.enabled=false",
            "spring.flyway.clean-disabled=false"
        })
public class CollectorRunWorkerIT extends PostgresIntegrationTestBase {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private CollectorRunWorker worker;

    @MockBean private MetricLoadService metricLoadService;

    @Test
    @DisplayName("CollectorRunWorker: claimNextRunId() безопасен для параллельного запуска (SKIP LOCKED)")
    void claimNextRunIdIsSkipLockedSafe() throws Exception {
        int containerId =
                jdbc.queryForObject(
                        "SELECT id FROM container WHERE code='bff' ORDER BY id LIMIT 1", Integer.class);
        int metricId =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE infra_type='okd_container' AND code='CPU_USAGE' LIMIT 1",
                        Integer.class);
        int productId = jdbc.queryForObject("SELECT id FROM product WHERE code='SNP' LIMIT 1", Integer.class);
        int envId = jdbc.queryForObject("SELECT id FROM environment WHERE code='dev' LIMIT 1", Integer.class);

        LocalDate to = LocalDate.now();
        LocalDate from = to.minusDays(1);

        int runId1 =
                jdbc.queryForObject(
                        """
                        INSERT INTO collector_run_log(
                          collector_type, days, date_slice_from, date_slice_to, infra_type,
                          started_at, status, product_id, environment_id, container_id, metric_id
                        )
                        VALUES('prometheus', 1, ?, ?, 'okd_container', NOW() - INTERVAL '2 seconds', 'queued', ?, ?, ?, ?)
                        RETURNING id
                        """,
                        Integer.class,
                        from,
                        to,
                        productId,
                        envId,
                        containerId,
                        metricId);
        int runId2 =
                jdbc.queryForObject(
                        """
                        INSERT INTO collector_run_log(
                          collector_type, days, date_slice_from, date_slice_to, infra_type,
                          started_at, status, product_id, environment_id, container_id, metric_id
                        )
                        VALUES('prometheus', 1, ?, ?, 'okd_container', NOW() - INTERVAL '1 seconds', 'queued', ?, ?, ?, ?)
                        RETURNING id
                        """,
                        Integer.class,
                        from,
                        to,
                        productId,
                        envId,
                        containerId,
                        metricId);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> f1 =
                    pool.submit(
                            () -> {
                                ready.countDown();
                                start.await();
                                return worker.claimNextRunId();
                            });
            Future<Integer> f2 =
                    pool.submit(
                            () -> {
                                ready.countDown();
                                start.await();
                                return worker.claimNextRunId();
                            });

            ready.await();
            start.countDown();

            Integer c1 = f1.get();
            Integer c2 = f2.get();
            assertThat(c1).isNotNull();
            assertThat(c2).isNotNull();

            Set<Integer> claimed = new HashSet<>(List.of(c1, c2));
            assertThat(claimed).as("two concurrent claims must return different ids").hasSize(2);
            assertThat(claimed).contains(runId1, runId2);

            Integer runningCount =
                    jdbc.queryForObject(
                            "SELECT COUNT(*) FROM collector_run_log WHERE id IN (?, ?) AND status='running'",
                            Integer.class,
                            runId1,
                            runId2);
            assertThat(runningCount).as("both claimed runs are marked running").isEqualTo(2);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("CollectorRunWorker: queued → running → success; считает pointsWritten и не пишет ошибок")
    void processRunWritesSuccessAndCounts() {
        int containerId =
                jdbc.queryForObject(
                        "SELECT id FROM container WHERE code='bff' ORDER BY id LIMIT 1", Integer.class);
        int metricId =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE infra_type='okd_container' AND code='CPU_USAGE' LIMIT 1",
                        Integer.class);
        int ctId =
                jdbc.queryForObject(
                        "SELECT id FROM collect_target WHERE infra_type='okd_container' AND container_id = ? ORDER BY id LIMIT 1",
                        Integer.class,
                        containerId);
        int productId = jdbc.queryForObject("SELECT id FROM product WHERE code='SNP' LIMIT 1", Integer.class);
        int envId = jdbc.queryForObject("SELECT id FROM environment WHERE code='dev' LIMIT 1", Integer.class);

        LocalDate to = LocalDate.now();
        LocalDate from = to.minusDays(1);

        int runId =
                jdbc.queryForObject(
                        """
                        INSERT INTO collector_run_log(
                          collector_type, days, date_slice_from, date_slice_to, infra_type,
                          started_at, status, product_id, environment_id, container_id, metric_id
                        )
                        VALUES('prometheus', 1, ?, ?, 'okd_container', NOW(), 'queued', ?, ?, ?, ?)
                        RETURNING id
                        """,
                        Integer.class,
                        from,
                        to,
                        productId,
                        envId,
                        containerId,
                        metricId);

        when(metricLoadService.load(any(MetricLoadRequest.class)))
                .thenReturn(new MetricLoadResult(1, 200, ctId, metricId, List.of()));

        worker.tick();

        String status = jdbc.queryForObject("SELECT status FROM collector_run_log WHERE id = ?", String.class, runId);
        Integer points =
                jdbc.queryForObject(
                        "SELECT service_metrics_count FROM collector_run_log WHERE id = ?", Integer.class, runId);
        Integer errors =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM collector_run_errors WHERE run_id = ?", Integer.class, runId);

        assertThat(status).isEqualTo("success");
        assertThat(points).as("pointsWritten aggregated into service_metrics_count").isEqualTo(1);
        assertThat(errors).as("no errors expected on happy path").isEqualTo(0);
    }

    @Test
    @DisplayName("CollectorRunWorker: ошибка одной метрики пишется в collector_run_errors и run остаётся success")
    void processRunCapturesErrorsButContinues() {
        int containerId =
                jdbc.queryForObject(
                        "SELECT id FROM container WHERE code='bff' ORDER BY id LIMIT 1", Integer.class);
        int metricId =
                jdbc.queryForObject(
                        "SELECT id FROM metric_catalog WHERE infra_type='okd_container' AND code='CPU_USAGE' LIMIT 1",
                        Integer.class);
        int productId = jdbc.queryForObject("SELECT id FROM product WHERE code='SNP' LIMIT 1", Integer.class);
        int envId = jdbc.queryForObject("SELECT id FROM environment WHERE code='dev' LIMIT 1", Integer.class);

        LocalDate to = LocalDate.now();
        LocalDate from = to.minusDays(1);

        int runId =
                jdbc.queryForObject(
                        """
                        INSERT INTO collector_run_log(
                          collector_type, days, date_slice_from, date_slice_to, infra_type,
                          started_at, status, product_id, environment_id, container_id, metric_id
                        )
                        VALUES('prometheus', 1, ?, ?, 'okd_container', NOW(), 'queued', ?, ?, ?, ?)
                        RETURNING id
                        """,
                        Integer.class,
                        from,
                        to,
                        productId,
                        envId,
                        containerId,
                        metricId);

        // load() fails; resolvePrometheus() also fails so resolveForError() won't attempt real HTTP.
        doThrow(new RuntimeException("boom")).when(metricLoadService).load(any(MetricLoadRequest.class));
        doThrow(new RuntimeException("resolve boom")).when(metricLoadService).resolvePrometheus(any(MetricLoadRequest.class));

        worker.tick();

        String status = jdbc.queryForObject("SELECT status FROM collector_run_log WHERE id = ?", String.class, runId);
        Integer points =
                jdbc.queryForObject(
                        "SELECT service_metrics_count FROM collector_run_log WHERE id = ?", Integer.class, runId);
        Integer errors =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM collector_run_errors WHERE run_id = ?", Integer.class, runId);

        assertThat(status).isEqualTo("success");
        assertThat(points).as("failed task returns 0 points").isEqualTo(0);
        assertThat(errors).as("error is captured into collector_run_errors").isEqualTo(1);
    }

    @Test
    @DisplayName(
            "CollectorRunWorker: при metric_id в журнале и пустом virtual_machine_collect_config вызывается init — "
                    + "run не завершается «нет задач» (регрессия: ранний return без init)")
    void processRun_metricIdSet_emptyVmCollectConfig_initializesThenSucceeds() {
        int vmId =
                jdbc.queryForObject(
                        """
                        SELECT v.id
                        FROM virtual_machine v
                        JOIN product_environment pec ON pec.id = v.product_environment_id
                        JOIN product p ON p.id = pec.product_id
                        JOIN environment e ON e.id = pec.environment_id
                        WHERE p.code = 'SNP' AND e.code = 'dev' AND v.host_name = 'vm-dev'
                        """,
                        Integer.class);
        int metricId =
                jdbc.queryForObject(
                        """
                        SELECT id FROM metric_catalog
                        WHERE infra_type = 'vm' AND handler_type = 'prometheus'
                        ORDER BY id LIMIT 1
                        """,
                        Integer.class);
        int ctId =
                jdbc.queryForObject(
                        "SELECT id FROM collect_target WHERE infra_type = 'vm' AND virtual_machine_id = ?",
                        Integer.class,
                        vmId);
        int productId = jdbc.queryForObject("SELECT id FROM product WHERE code = 'SNP'", Integer.class);
        int envId = jdbc.queryForObject("SELECT id FROM environment WHERE code = 'dev'", Integer.class);

        jdbc.update("DELETE FROM virtual_machine_collect_config WHERE virtual_machine_id = ?", vmId);

        LocalDate to = LocalDate.now();
        LocalDate from = to.minusDays(1);
        int runId =
                jdbc.queryForObject(
                        """
                        INSERT INTO collector_run_log(
                          collector_type, days, date_slice_from, date_slice_to, infra_type,
                          started_at, status, product_id, environment_id, virtual_machine_id, metric_id
                        )
                        VALUES('prometheus', 1, ?, ?, 'vm', NOW(), 'queued', ?, ?, ?, ?)
                        RETURNING id
                        """,
                        Integer.class,
                        from,
                        to,
                        productId,
                        envId,
                        vmId,
                        metricId);

        when(metricLoadService.load(any(MetricLoadRequest.class)))
                .thenReturn(new MetricLoadResult(1, 200, ctId, metricId, List.of()));

        worker.processRun(runId);

        String status = jdbc.queryForObject("SELECT status FROM collector_run_log WHERE id = ?", String.class, runId);
        Integer vccEnabled =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*)::int FROM virtual_machine_collect_config
                        WHERE virtual_machine_id = ? AND enabled IS TRUE
                        """,
                        Integer.class,
                        vmId);

        assertThat(status).isEqualTo("success");
        assertThat(vccEnabled)
                .as("воркер должен заново создать включённые конфиги VM, даже если в журнале уже задан metric_id")
                .isPositive();
    }

    @Test
    @DisplayName("CollectorRunWorker: reclaimStaleRunningRuns помечает давно running как failed")
    void reclaimStaleRunningMarksFailed() {
        int productId = jdbc.queryForObject("SELECT id FROM product WHERE code='SNP' LIMIT 1", Integer.class);
        int envId = jdbc.queryForObject("SELECT id FROM environment WHERE code='dev' LIMIT 1", Integer.class);
        int id =
                jdbc.queryForObject(
                        """
                        INSERT INTO collector_run_log(
                          collector_type, trigger_source, days, date_slice_from, date_slice_to,
                          started_at, status, claimed_at, product_id, environment_id
                        )
                        VALUES('prometheus', 'cli', 1, CURRENT_DATE, CURRENT_DATE,
                               NOW(), 'running', NOW() - INTERVAL '3 hours', ?, ?)
                        RETURNING id
                        """,
                        Integer.class,
                        productId,
                        envId);
        worker.reclaimStaleRunningRuns();
        String status = jdbc.queryForObject("SELECT status FROM collector_run_log WHERE id = ?", String.class, id);
        assertThat(status).isEqualTo("failed");
        jdbc.update("DELETE FROM collector_run_log WHERE id = ?", id);
    }
}


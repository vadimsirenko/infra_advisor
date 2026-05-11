package com.infraadvisor.service;

import com.infraadvisor.domain.InfraTypeCodes;
import com.infraadvisor.service.analysis.AnalysisContextBatchLoader;
import com.infraadvisor.service.OkdVmMetricCollectService;
import com.infraadvisor.service.snapshot.AnalysisSnapshotRepository;
import com.infraadvisor.service.snapshot.AnalysisSnapshotService;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Future;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Воркер обработки журнала collector_run_log для задач анализа (task_type=analysis).
 *
 * <p>Требование: максимум 4 потока на обработку списка объектов.
 * Поэтому в одном тике забираем до 4 queued-заданий и исполняем параллельно.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
        name = "analysis.collector-log-worker.enabled",
        havingValue = "true",
        matchIfMissing = true)
public class CollectorAnalysisRunWorker {

    private final JdbcTemplate jdbc;
    private final AsyncTaskExecutor collectorRunWorkerExecutor;
    private final AnalysisSnapshotRepository snapshotRepository;
    private final AnalysisSnapshotService snapshotService;
    private final AnalysisContextBatchLoader contextBatchLoader;
    private final OkdVmMetricCollectService okdVmMetricCollectService;

    @Scheduled(fixedDelayString = "${analysis.collector-log-worker.tick-delay-ms:3000}")
    public void tick() {
        List<Integer> runIds = claimNextBatch(4);
        if (runIds.isEmpty()) return;

        List<Future<?>> futures = new ArrayList<>();
        for (Integer id : runIds) {
            futures.add(collectorRunWorkerExecutor.submit(() -> processOne(id)));
        }
        // Дожидаемся завершения батча, чтобы не накапливать бесконечные таски.
        for (Future<?> f : futures) {
            try {
                f.get();
            } catch (Exception ignored) {
                // ошибки пишем в журнал внутри processOne
            }
        }
    }

    @Transactional
    List<Integer> claimNextBatch(int limit) {
        if (limit < 1) return List.of();
        return jdbc.query(
                """
                WITH c AS (
                  SELECT id
                  FROM collector_run_log
                  WHERE status = 'queued'
                    AND task_type = 'analysis'
                  ORDER BY started_at, id
                  FOR UPDATE SKIP LOCKED
                  LIMIT ?
                )
                UPDATE collector_run_log r
                SET status='running', claimed_at=NOW()
                FROM c
                WHERE r.id = c.id
                RETURNING r.id
                """,
                (rs, i) -> (Integer) rs.getObject(1),
                limit);
    }

    void processOne(Integer collectorRunId) {
        if (collectorRunId == null) return;
        try {
            // Берём параметры задания из журнала.
            var p =
                    jdbc.query(
                                    """
                                    SELECT infra_type, okd_id, virtual_machine_id, container_id, product_id, environment_id, date_slice_from, date_slice_to
                                    FROM collector_run_log
                                    WHERE id = ?
                                    """,
                                    (rs, i) -> new Object[] {
                                        rs.getString(1),
                                        (Integer) rs.getObject(2),
                                        (Integer) rs.getObject(3),
                                        (Integer) rs.getObject(4),
                                        (Integer) rs.getObject(5),
                                        (Integer) rs.getObject(6),
                                        rs.getDate(7) != null ? rs.getDate(7).toLocalDate() : null,
                                        rs.getDate(8) != null ? rs.getDate(8).toLocalDate() : null
                                    },
                                    collectorRunId)
                            .stream()
                            .findFirst()
                            .orElse(null);
            if (p == null) {
                fail(collectorRunId, "Не найдено задание");
                return;
            }
            String infra = p[0] != null ? String.valueOf(p[0]).trim().toLowerCase() : "";
            Integer okdId = (Integer) p[1];
            Integer vmId = (Integer) p[2];
            Integer containerId = (Integer) p[3];
            Integer productId = (Integer) p[4];
            Integer envId = (Integer) p[5];
            java.time.LocalDate fromDay = (java.time.LocalDate) p[6];
            java.time.LocalDate toDay = (java.time.LocalDate) p[7];
            if (fromDay == null || toDay == null) {
                fail(collectorRunId, "Период не задан");
                return;
            }

            OffsetDateTime fromTs = fromDay.atStartOfDay().atOffset(ZoneOffset.UTC);
            OffsetDateTime toTs = toDay.atTime(23, 59, 59).atOffset(ZoneOffset.UTC);

            Long analysisRunId;
            if (InfraTypeCodes.OKD_CONTAINER.equals(infra)) {
                if (containerId == null || productId == null || envId == null) {
                    fail(collectorRunId, "Для okd_container нужны container_id, product_id, environment_id");
                    return;
                }
                Integer ctId =
                        contextBatchLoader.resolveOkdContainerCollectTargetId(
                                containerId, productId, envId);
                if (ctId == null) {
                    fail(
                            collectorRunId,
                            "Не найден collect_target для container_id=" + containerId + " в контуре");
                    return;
                }
                analysisRunId =
                        snapshotRepository.enqueueRunForceOkdContainer(
                                containerId,
                                ctId,
                                fromTs,
                                toTs,
                                productId,
                                envId,
                                "");
            } else {
                Integer ctId =
                        InfraTypeCodes.VM.equals(infra) && vmId != null
                                ? okdVmMetricCollectService.resolveOrInsertVmCollectTarget(vmId)
                                : InfraTypeCodes.OKD.equals(infra) && okdId != null
                                        ? okdVmMetricCollectService.resolveOrInsertOkdCollectTarget(okdId)
                                        : null;
                if (ctId == null) {
                    fail(
                            collectorRunId,
                            "Не удалось определить collect_target для infra_type="
                                    + infra
                                    + " vm_id="
                                    + vmId
                                    + " okd_id="
                                    + okdId);
                    return;
                }
                // Ставим в очередь analysis_run (force) и сразу считаем (чтобы результат был готов для UI).
                analysisRunId =
                        snapshotRepository.enqueueRunForce(
                                InfraTypeCodes.VM.equals(infra) ? InfraTypeCodes.VM : InfraTypeCodes.OKD,
                                vmId,
                                okdId,
                                fromTs,
                                toTs,
                                productId,
                                envId,
                                ctId,
                                "");
            }
            if (analysisRunId == null) {
                fail(collectorRunId, "Не удалось поставить analysis_run в очередь");
                return;
            }
            snapshotService.computeAndStoreRun(analysisRunId);

            jdbc.update(
                    """
                    UPDATE collector_run_log
                    SET status='success',
                        iteration_finished_at = NOW(),
                        completed_at = NOW(),
                        service_metrics_count = 0,
                        app_metrics_count = 0,
                        error_message = NULL
                    WHERE id = ?
                    """,
                    collectorRunId);
        } catch (Exception e) {
            log.error("Задание collector_run_log id={} (analysis) завершилось с ошибкой", collectorRunId, e);
            fail(collectorRunId, e.getMessage());
        }
    }

    private void fail(Integer runId, String msg) {
        log.warn("collector_run_log id={} помечено как failed: {}", runId, msg == null ? "" : msg);
        try {
            jdbc.update(
                    """
                    UPDATE collector_run_log
                    SET status='failed',
                        completed_at = NOW(),
                        error_message = ?
                    WHERE id = ?
                    """,
                    msg == null ? "" : msg,
                    runId);
        } catch (Exception ex) {
            log.warn("failed to mark collector_run_log {} as failed: {}", runId, ex.toString());
        }
    }
}


package com.infraadvisor.service.snapshot;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Воркер очереди снапшотов анализа.
 *
 * <p>Работает как {@code CollectorRunWorker}, но для анализа карточки ресурса:
 * - берёт самый старый queued
 * - помечает running
 * - считает и сохраняет результат
 *
 * <p>По умолчанию включён. Можно выключить через {@code analysis.snapshot.worker.enabled=false}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
        name = "analysis.snapshot.worker.enabled",
        havingValue = "true",
        matchIfMissing = true)
public class AnalysisSnapshotWorker {

    private final AnalysisSnapshotRepository repo;
    private final AnalysisSnapshotService snapshotService;

    @Scheduled(fixedDelayString = "${analysis.snapshot.worker.tick-delay-ms:5000}")
    public void tick() {
        Long runId = claimNext();
        if (runId == null) {
            return;
        }
        try {
            snapshotService.computeAndStoreRun(runId);
        } catch (Exception e) {
            AnalysisSnapshotRepository.RunParams p = null;
            try {
                p = repo.loadRunParams(runId);
            } catch (Exception ignored) {
                // контекст для лога — по возможности
            }
            log.error(
                    "Снапшот analysis_run id={} завершился с ошибкой: infra_type={} vm_id={} okd_id={} container_id={} collect_target_id={} from_ts={} to_ts={}",
                    runId,
                    p != null ? p.infraType() : null,
                    p != null ? p.virtualMachineId() : null,
                    p != null ? p.okdId() : null,
                    p != null ? p.containerId() : null,
                    p != null ? p.collectTargetId() : null,
                    p != null && p.fromTs() != null ? p.fromTs().toString() : null,
                    p != null && p.toTs() != null ? p.toTs().toString() : null,
                    e);
            try {
                repo.markRunFailed(runId, e.getMessage());
            } catch (Exception ignored) {
                // если и запись ошибки упала — просто не роняем воркер
            }
        }
    }

    /** Захват одной queued-записи должен быть транзакционным (FOR UPDATE SKIP LOCKED). */
    @Transactional
    Long claimNext() {
        return repo.claimNextQueuedRunId();
    }
}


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
            log.warn("analysis snapshot run {} failed: {}", runId, e.toString());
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


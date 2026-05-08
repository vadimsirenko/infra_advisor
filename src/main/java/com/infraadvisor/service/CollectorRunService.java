package com.infraadvisor.service;

import com.infraadvisor.domain.CollectorRunLog;
import com.infraadvisor.dto.CollectorRunDtos.CollectorRunRequest;
import com.infraadvisor.dto.CollectorRunDtos.CollectorRunResult;
import com.infraadvisor.repository.CollectorRunLogRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class CollectorRunService {

    private final CollectorRunLogRepository collectorRunLogRepository;

    @Transactional
    public CollectorRunResult run(CollectorRunRequest req) {
        long startedAt = System.nanoTime();
        String collector = req.collector() == null ? "" : req.collector().trim().toLowerCase();
        if (!"prometheus".equals(collector)) {
            return new CollectorRunResult(null, 0, 0, 0, "failed", "Поддерживается только collector=prometheus");
        }
        if (req.fromDate() == null || req.fromDate().isBlank() || req.toDate() == null || req.toDate().isBlank()) {
            return new CollectorRunResult(null, 0, 0, 0, "failed", "from_date и to_date обязательны");
        }
        LocalDate fromDate;
        LocalDate toDate;
        try {
            fromDate = LocalDate.parse(req.fromDate().trim());
            toDate = LocalDate.parse(req.toDate().trim());
        } catch (Exception ex) {
            return new CollectorRunResult(null, 0, 0, 0, "failed", "Ожидаются from_date/to_date в формате YYYY-MM-DD");
        }
        if (toDate.isBefore(fromDate)) {
            return new CollectorRunResult(null, 0, 0, 0, "failed", "to_date должен быть >= from_date");
        }
        long days = ChronoUnit.DAYS.between(fromDate, toDate) + 1;
        if (days < 1 || days > 366) {
            return new CollectorRunResult(null, 0, 0, 0, "failed", "Диапазон должен быть от 1 до 366 дней");
        }

        String infra = req.infraType() == null ? "" : req.infraType().trim().toLowerCase();
        if (!Set.of("okd", "vm", "okd_container").contains(infra)) {
            return new CollectorRunResult(null, 0, 0, 0, "failed", "infra_type должен быть okd, vm или okd_container");
        }

        CollectorRunLog runLog = new CollectorRunLog();
        runLog.setCollectorType(collector);
        runLog.setTaskType("metrics");
        runLog.setTriggerSource("ui");
        runLog.setDays((int) days);
        runLog.setDateSliceFrom(fromDate);
        runLog.setDateSliceTo(toDate);
        runLog.setStartedAt(Instant.now());
        runLog.setStatus("queued");
        runLog.setProductId(req.productId());
        runLog.setEnvironmentId(req.environmentId());
        runLog.setInfraType(infra);
        runLog.setMetricId(req.metricId());
        // object_id is optional: if empty, worker will process all objects by filters.
        if (req.objectId() != null) {
            setObjectIdOnLog(runLog, infra, req.objectId());
        }
        collectorRunLogRepository.save(runLog);
        long ms = (System.nanoTime() - startedAt) / 1_000_000;
        log.info(
                "collector run queued in {} ms (runId={}, infraType={}, days={}, productId={}, environmentId={}, metricId={}, objectId={})",
                ms,
                runLog.getId(),
                infra,
                days,
                req.productId(),
                req.environmentId(),
                req.metricId(),
                req.objectId());
        return new CollectorRunResult(runLog.getId(), 0, 0, 0, "queued", null);
    }

    private static void setObjectIdOnLog(CollectorRunLog log, String infra, Integer objectId) {
        if (objectId == null) return;
        switch (infra) {
            case "okd_container" -> log.setContainerId(objectId);
            case "okd" -> log.setOkdId(objectId);
            case "vm" -> log.setVirtualMachineId(objectId);
            default -> {}
        }
    }
}


package com.infraadvisor.service;

import com.infraadvisor.domain.CollectorRunLog;
import com.infraadvisor.domain.InfraTypeCodes;
import com.infraadvisor.domain.MonitoredService;
import com.infraadvisor.dto.AnalysisSnapshotRunDtos.AnalysisSnapshotRunRequest;
import com.infraadvisor.dto.AnalysisSnapshotRunDtos.AnalysisSnapshotRunResponse;
import com.infraadvisor.repository.CollectorRunLogRepository;
import com.infraadvisor.repository.MonitoredServiceRepository;
import com.infraadvisor.repository.OkdEntityRepository;
import com.infraadvisor.repository.VirtualMachineEntityRepository;
import com.infraadvisor.service.analysis.AnalysisContextBatchLoader;
import com.infraadvisor.service.analysis.AnalysisContextBatchLoader.PecContext;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Постановка задач анализа в единый журнал {@code collector_run_log} (task_type=analysis).
 *
 * <p>Одна строка журнала = один объект (VM, OKD namespace или контейнер OKD).
 * Если фильтры не ограничивают объект — создаём строки по всем объектам из выборки.
 *
 * <p>Реальное выполнение — в воркере (см. {@code CollectorAnalysisRunWorker}).
 */
@Service
@RequiredArgsConstructor
public class CollectorAnalysisRunService {

    private static final Set<String> ALLOWED_INFRA = Set.of("vm", "okd", InfraTypeCodes.OKD_CONTAINER);

    private final CollectorRunLogRepository collectorRunLogRepository;
    private final VirtualMachineEntityRepository virtualMachineEntityRepository;
    private final OkdEntityRepository okdEntityRepository;
    private final MonitoredServiceRepository monitoredServiceRepository;
    private final AnalysisContextBatchLoader contextBatchLoader;

    @Transactional
    public AnalysisSnapshotRunResponse enqueue(AnalysisSnapshotRunRequest req) {
        if (req == null) throw new IllegalArgumentException("Тело запроса обязательно");
        if (req.fromTs() == null || req.fromTs().isBlank() || req.toTs() == null || req.toTs().isBlank()) {
            throw new IllegalArgumentException("from_ts и to_ts обязательны");
        }
        LocalDate from;
        LocalDate to;
        try {
            from = LocalDate.parse(req.fromTs().trim().substring(0, 10));
            to = LocalDate.parse(req.toTs().trim().substring(0, 10));
        } catch (Exception e) {
            throw new IllegalArgumentException("from_ts/to_ts: ожидается ISO дата-время, например 2026-05-01T00:00:00");
        }
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("to_ts должен быть >= from_ts");
        }
        int days = (int) ChronoUnit.DAYS.between(from, to) + 1;
        if (days < 1 || days > 366) {
            throw new IllegalArgumentException("Диапазон должен быть от 1 до 366 дней");
        }

        boolean allObjects = Boolean.TRUE.equals(req.allObjects());
        String infra = req.infraType() == null ? "" : req.infraType().trim().toLowerCase(Locale.ROOT);
        if (!allObjects && !ALLOWED_INFRA.contains(infra)) {
            throw new IllegalArgumentException(
                    "infra_type должен быть vm, okd или okd_container (или all_objects=true)");
        }

        Instant started = Instant.now();
        List<CollectorRunLog> toSave = new ArrayList<>();

        if (allObjects) {
            for (var v : virtualMachineEntityRepository.listForFilters(null, null)) {
                toSave.add(buildVmRun(from, to, days, started, v.getProductId(), v.getEnvironmentId(), v.getId(), "analysis_all"));
            }
            for (var o : okdEntityRepository.listForFilters(null, null)) {
                toSave.add(buildOkdRun(from, to, days, started, o.getProductId(), o.getEnvironmentId(), o.getId(), "analysis_all"));
            }
            for (MonitoredService s :
                    monitoredServiceRepository.findLinkedViaOkdPec(null, null, InfraTypeCodes.OKD_CONTAINER)) {
                PecContext pec =
                        contextBatchLoader
                                .loadPecContextBatch(List.of(s.getId()))
                                .getOrDefault(s.getId(), new PecContext(null, null));
                toSave.add(
                        buildContainerRun(
                                from,
                                to,
                                days,
                                started,
                                pec.productId(),
                                pec.environmentId(),
                                s.getId(),
                                "analysis_all"));
            }
        } else if ("vm".equals(infra)) {
            if (req.objectId() != null) {
                Integer id = req.objectId();
                var v = virtualMachineEntityRepository.findById(id).orElse(null);
                if (v != null) {
                    // product/environment берём из списка, если надо — но для очереди достаточно id.
                    toSave.add(buildVmRun(from, to, days, started, req.productId(), req.environmentId(), id, "analysis"));
                }
            } else {
                for (var v : virtualMachineEntityRepository.listForFilters(req.productId(), req.environmentId())) {
                    toSave.add(buildVmRun(from, to, days, started, v.getProductId(), v.getEnvironmentId(), v.getId(), "analysis"));
                }
            }
        } else if (InfraTypeCodes.OKD_CONTAINER.equals(infra)) {
            if (req.objectId() != null) {
                Integer id = req.objectId();
                monitoredServiceRepository
                        .findById(id)
                        .ifPresent(
                                s ->
                                        toSave.add(
                                                buildContainerRun(
                                                        from,
                                                        to,
                                                        days,
                                                        started,
                                                        req.productId(),
                                                        req.environmentId(),
                                                        id,
                                                        "analysis")));
            } else {
                for (MonitoredService s :
                        monitoredServiceRepository.findLinkedViaOkdPec(
                                req.productId(), req.environmentId(), InfraTypeCodes.OKD_CONTAINER)) {
                    PecContext pec =
                            contextBatchLoader
                                    .loadPecContextBatch(List.of(s.getId()))
                                    .getOrDefault(s.getId(), new PecContext(null, null));
                    Integer pid = pec.productId() != null ? pec.productId() : req.productId();
                    Integer eid = pec.environmentId() != null ? pec.environmentId() : req.environmentId();
                    toSave.add(buildContainerRun(from, to, days, started, pid, eid, s.getId(), "analysis"));
                }
            }
        } else { // okd
            if (req.objectId() != null) {
                Integer id = req.objectId();
                var o = okdEntityRepository.findById(id).orElse(null);
                if (o != null) {
                    toSave.add(buildOkdRun(from, to, days, started, req.productId(), req.environmentId(), id, "analysis"));
                }
            } else {
                for (var o : okdEntityRepository.listForFilters(req.productId(), req.environmentId())) {
                    toSave.add(buildOkdRun(from, to, days, started, o.getProductId(), o.getEnvironmentId(), o.getId(), "analysis"));
                }
            }
        }

        if (!toSave.isEmpty()) {
            collectorRunLogRepository.saveAll(toSave);
        }
        return new AnalysisSnapshotRunResponse(toSave.size());
    }

    private static CollectorRunLog base(
            LocalDate from,
            LocalDate to,
            int days,
            Instant started,
            Integer productId,
            Integer envId,
            String triggerSource) {
        CollectorRunLog run = new CollectorRunLog();
        run.setTaskType("analysis");
        run.setCollectorType("analysis");
        run.setTriggerSource(triggerSource != null && !triggerSource.isBlank() ? triggerSource : "analysis");
        run.setDays(days);
        run.setDateSliceFrom(from);
        run.setDateSliceTo(to);
        run.setStartedAt(started);
        run.setStatus("queued");
        run.setProductId(productId);
        run.setEnvironmentId(envId);
        return run;
    }

    private static CollectorRunLog buildVmRun(
            LocalDate from,
            LocalDate to,
            int days,
            Instant started,
            Integer productId,
            Integer envId,
            Integer vmId,
            String triggerSource) {
        CollectorRunLog run = base(from, to, days, started, productId, envId, triggerSource);
        run.setInfraType("vm");
        run.setVirtualMachineId(vmId);
        return run;
    }

    private static CollectorRunLog buildOkdRun(
            LocalDate from,
            LocalDate to,
            int days,
            Instant started,
            Integer productId,
            Integer envId,
            Integer okdId,
            String triggerSource) {
        CollectorRunLog run = base(from, to, days, started, productId, envId, triggerSource);
        run.setInfraType("okd");
        run.setOkdId(okdId);
        return run;
    }

    private static CollectorRunLog buildContainerRun(
            LocalDate from,
            LocalDate to,
            int days,
            Instant started,
            Integer productId,
            Integer envId,
            Integer containerId,
            String triggerSource) {
        CollectorRunLog run = base(from, to, days, started, productId, envId, triggerSource);
        run.setInfraType(InfraTypeCodes.OKD_CONTAINER);
        run.setContainerId(containerId);
        return run;
    }
}


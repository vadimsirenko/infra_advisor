package com.infraadvisor.service.snapshot;

import com.infraadvisor.domain.InfraTypeCodes;
import com.infraadvisor.dto.AnalyzeDtos;
import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import com.infraadvisor.dto.ResourceDetailSnapshotDtos.SnapshotResponse;
import com.infraadvisor.dto.ResourceDetailSnapshotDtos.SnapshotStatus;
import com.infraadvisor.repository.OkdEntityRepository;
import com.infraadvisor.repository.RecommendationRuleRepository;
import com.infraadvisor.repository.VirtualMachineEntityRepository;
import com.infraadvisor.service.AnalysisService;
import com.infraadvisor.service.ResourceCardRecommendationPolicy;
import com.infraadvisor.service.analysis.AnalysisWindowDefaults;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Сервис снапшотов карточки ресурса.
 *
 * <p>Идея: считать и сохранять результат один раз (по расписанию/очереди), а UI читать готовый снапшот,
 * чтобы левая и правая панель не расходились.
 */
@Service
@RequiredArgsConstructor
public class AnalysisSnapshotService {

    private final AnalysisSnapshotRepository repo;
    private final AnalysisService analysisService;
    private final VirtualMachineEntityRepository virtualMachineEntityRepository;
    private final OkdEntityRepository okdEntityRepository;
    private final RecommendationRuleRepository recommendationRuleRepository;

    /**
     * Снапшот карточки VM/OKD.
     *
     * <p>Если {@code from_ts} и {@code to_ts} не переданы — берётся последний успешный прогон по объекту; если его
     * нет — постановка в очередь на окно по умолчанию ({@link AnalysisWindowDefaults}).
     */
    @Transactional
    public SnapshotResponse getOrEnqueueVmOkdSnapshot(String infraType, Integer vmId, Integer okdId, String fromTs, String toTs) {
        String infra = normalizeInfra(infraType);
        if (!InfraTypeCodes.VM.equals(infra) && !InfraTypeCodes.OKD.equals(infra)) {
            throw new IllegalArgumentException("Поддерживаются только infra_type=vm или infra_type=okd");
        }
        boolean useLatest =
                (fromTs == null || fromTs.isBlank()) && (toTs == null || toTs.isBlank());
        if (useLatest) {
            Long latestId = repo.findLatestReadyRunId(infra, vmId, okdId);
            if (latestId != null) {
                return buildReadySnapshotResponse(latestId);
            }
        }

        OffsetDateTime from =
                useLatest ? AnalysisWindowDefaults.snapshotFromInclusiveUtc() : parseTsUtc(fromTs, "from_ts");
        OffsetDateTime to =
                useLatest ? AnalysisWindowDefaults.snapshotToInclusiveUtc() : parseTsUtc(toTs, "to_ts");

        Long readyId = repo.findReadyRunId(infra, vmId, okdId, from, to);
        if (readyId != null) {
            return buildReadySnapshotResponse(readyId);
        }

        // Данных нет — ставим в очередь.
        Integer productId = null;
        Integer environmentId = null;
        Integer collectTargetId = null;
        if (InfraTypeCodes.VM.equals(infra) && vmId != null) {
            var v = virtualMachineEntityRepository.listForFilters(null, null).stream()
                    .filter(x -> vmId.equals(x.getId()))
                    .findFirst()
                    .orElse(null);
            if (v != null) {
                productId = v.getProductId();
                environmentId = v.getEnvironmentId();
            }
        }
        if (InfraTypeCodes.OKD.equals(infra) && okdId != null) {
            var o = okdEntityRepository.listForFilters(null, null).stream()
                    .filter(x -> okdId.equals(x.getId()))
                    .findFirst()
                    .orElse(null);
            if (o != null) {
                productId = o.getProductId();
                environmentId = o.getEnvironmentId();
            }
        }

        String rulesVersion = computeRulesVersionBestEffort();
        Long runId = repo.enqueueRunIfAbsent(infra, vmId, okdId, from, to, productId, environmentId, collectTargetId, rulesVersion);
        return new SnapshotResponse(
                SnapshotStatus.QUEUED,
                runId,
                null,
                rulesVersion,
                null,
                List.of(),
                null,
                null,
                null,
                from.toString(),
                to.toString());
    }

    private SnapshotResponse buildReadySnapshotResponse(long readyId) {
        var run = repo.loadRun(readyId);
        var params = repo.loadRunParams(readyId);
        var recs = repo.loadRecommendations(readyId);
        var sizing = repo.loadSizingRow(readyId);
        String af = params != null && params.fromTs() != null ? params.fromTs().toString() : null;
        String at = params != null && params.toTs() != null ? params.toTs().toString() : null;
        var effRecs = ResourceCardRecommendationPolicy.effectiveRecommendations(sizing, recs);
        double rawLs = run != null && run.loadScore() != null ? run.loadScore() : 0.0;
        double effLs = ResourceCardRecommendationPolicy.effectiveLoadScore(sizing, recs, rawLs);
        boolean hasIssues = ResourceCardRecommendationPolicy.effectiveHasIssues(sizing, recs);
        return new SnapshotResponse(
                SnapshotStatus.READY,
                readyId,
                run == null ? null : run.completedAt(),
                run == null ? "" : run.rulesVersion(),
                run == null ? null : run.collectTargetId(),
                effRecs,
                sizing,
                effLs,
                hasIssues,
                af,
                at);
    }

    /** Принудительно поставить пересчёт снапшотов в очередь (даже если снапшоты уже есть). */
    @Transactional
    public int enqueueRecompute(
            String infraType,
            Integer productId,
            Integer environmentId,
            Integer objectId,
            String fromTs,
            String toTs,
            boolean allObjects) {
        String infra = normalizeInfra(infraType);
        OffsetDateTime from = parseTsUtc(fromTs, "from_ts");
        OffsetDateTime to = parseTsUtc(toTs, "to_ts");
        String rulesVersion = computeRulesVersionBestEffort();

        int queued = 0;
        boolean wantAll = allObjects;
        if (wantAll) {
            // Все VM и OKD, игнорируя фильтры infraType.
            for (var v : virtualMachineEntityRepository.listForFilters(null, null)) {
                repo.enqueueRunForce(InfraTypeCodes.VM, v.getId(), null, from, to, v.getProductId(), v.getEnvironmentId(), null, rulesVersion);
                queued++;
            }
            for (var o : okdEntityRepository.listForFilters(null, null)) {
                repo.enqueueRunForce(InfraTypeCodes.OKD, null, o.getId(), from, to, o.getProductId(), o.getEnvironmentId(), null, rulesVersion);
                queued++;
            }
            return queued;
        }

        if (!InfraTypeCodes.VM.equals(infra) && !InfraTypeCodes.OKD.equals(infra)) {
            throw new IllegalArgumentException("Поддерживаются только infra_type=vm или infra_type=okd");
        }

        if (InfraTypeCodes.VM.equals(infra)) {
            if (objectId != null) {
                var v = virtualMachineEntityRepository.listForFilters(null, null).stream().filter(x -> objectId.equals(x.getId())).findFirst().orElse(null);
                if (v != null) {
                    repo.enqueueRunForce(InfraTypeCodes.VM, v.getId(), null, from, to, v.getProductId(), v.getEnvironmentId(), null, rulesVersion);
                    return 1;
                }
                return 0;
            }
            for (var v : virtualMachineEntityRepository.listForFilters(productId, environmentId)) {
                repo.enqueueRunForce(InfraTypeCodes.VM, v.getId(), null, from, to, v.getProductId(), v.getEnvironmentId(), null, rulesVersion);
                queued++;
            }
            return queued;
        }

        // OKD
        if (objectId != null) {
            var o = okdEntityRepository.listForFilters(null, null).stream().filter(x -> objectId.equals(x.getId())).findFirst().orElse(null);
            if (o != null) {
                repo.enqueueRunForce(InfraTypeCodes.OKD, null, o.getId(), from, to, o.getProductId(), o.getEnvironmentId(), null, rulesVersion);
                return 1;
            }
            return 0;
        }
        for (var o : okdEntityRepository.listForFilters(productId, environmentId)) {
            repo.enqueueRunForce(InfraTypeCodes.OKD, null, o.getId(), from, to, o.getProductId(), o.getEnvironmentId(), null, rulesVersion);
            queued++;
        }
        return queued;
    }

    /**
     * Пересчитать и сохранить снапшот для {@code analysis_run.id}.
     *
     * <p>Вызывается воркером. Важно: это единственная точка, где мы реально считаем (дорого).
     */
    @Transactional
    public void computeAndStoreRun(long runId) {
        var run = repo.loadRun(runId);
        if (run == null) {
            throw new IllegalStateException("analysis_run не найден: id=" + runId);
        }

        var p = repo.loadRunParams(runId);
        if (p == null) {
            throw new IllegalStateException("analysis_run не найден (параметры): id=" + runId);
        }
        String infra = normalizeInfra(p.infraType());
        Integer okdId = p.okdId();
        Integer vmId = p.virtualMachineId();
        Integer containerId = p.containerId();
        OffsetDateTime from = p.fromTs();
        OffsetDateTime to = p.toTs();

        AnalysisService.SnapshotResourceAnalysis a;
        if (InfraTypeCodes.OKD_CONTAINER.equals(infra) && containerId != null) {
            a =
                    analysisService.analyzeOkdContainerForSnapshot(
                            containerId, p.productId(), p.environmentId(), from, to);
        } else {
            AnalyzeDtos.AnalyzeRequest areq =
                    new AnalyzeDtos.AnalyzeRequest(
                            from.toString(),
                            to.toString(),
                            null,
                            null,
                            null,
                            infra,
                            okdId,
                            vmId,
                            null);
            a = analysisService.analyzeResourceForSnapshot(areq);
        }
        ResourceSizingRow sizing = analysisService.buildSizingRowFromSnapshot(a);
        List<ServiceRecommendation> storeRecs =
                ResourceCardRecommendationPolicy.effectiveRecommendations(sizing, a.recommendations());
        double effLoad =
                ResourceCardRecommendationPolicy.effectiveLoadScore(sizing, a.recommendations(), a.loadScore());
        boolean effIssues = ResourceCardRecommendationPolicy.effectiveHasIssues(sizing, a.recommendations());
        Integer productId = null;
        Integer environmentId = null;
        if (InfraTypeCodes.VM.equals(infra) && vmId != null) {
            var v = virtualMachineEntityRepository.listForFilters(null, null).stream()
                    .filter(x -> vmId.equals(x.getId()))
                    .findFirst()
                    .orElse(null);
            if (v != null) {
                environmentId = v.getEnvironmentId();
                productId = v.getProductId();
            }
        } else if (InfraTypeCodes.OKD.equals(infra) && okdId != null) {
            var o = okdEntityRepository.listForFilters(null, null).stream()
                    .filter(x -> okdId.equals(x.getId()))
                    .findFirst()
                    .orElse(null);
            if (o != null) {
                environmentId = o.getEnvironmentId();
                productId = o.getProductId();
            }
        } else if (InfraTypeCodes.OKD_CONTAINER.equals(infra) && containerId != null) {
            productId = p.productId();
            environmentId = p.environmentId();
        }

        repo.replaceRunRecommendations(runId, storeRecs);
        repo.replaceRunSizing(runId, a.collectTargetId(), sizing);
        repo.updateRunComputedFields(
                runId,
                a.collectTargetId(),
                effLoad,
                effIssues,
                computeRulesVersionBestEffort(),
                productId,
                environmentId);
        repo.markRunSuccess(runId);
    }

    private static String normalizeInfra(String infraType) {
        return infraType == null ? "" : infraType.trim().toLowerCase();
    }

    private static OffsetDateTime parseTsUtc(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Поле " + field + " обязательно");
        }
        String s = raw.trim();
        try {
            // С оффсетом (…Z или +03:00)
            return OffsetDateTime.parse(s);
        } catch (DateTimeParseException ignored) {
            // Без оффсета: трактуем как UTC (как и анализ по суткам в сервисе).
            try {
                return OffsetDateTime.parse(s + "Z");
            } catch (DateTimeParseException e) {
                // Частый формат UI: yyyy-MM-ddTHH:mm:ss
                return OffsetDateTime.of(
                        java.time.LocalDateTime.parse(s),
                        ZoneOffset.UTC);
            }
        }
    }

    private String computeRulesVersionBestEffort() {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            // Простая «версия»: id + infra + status + prio + methodology_code + formula.
            // Этого достаточно, чтобы снапшоты пересчитывались при изменениях правил.
            var rules = recommendationRuleRepository.findEnabledWithFormula();
            rules.sort(java.util.Comparator.comparingInt(r -> r.getId() == null ? 0 : r.getId()));
            for (var r : rules) {
                String line =
                        (r.getId() == null ? "" : r.getId())
                                + "|"
                                + safe(r.getInfraType())
                                + "|"
                                + safe(r.getResultStatus())
                                + "|"
                                + (r.getPriority() == null ? 0 : r.getPriority())
                                + "|"
                                + safe(r.getMethodologyCode())
                                + "|"
                                + safe(r.getFormula());
                md.update(line.getBytes(StandardCharsets.UTF_8));
                md.update((byte) '\n');
            }
            return "sha256:" + HexFormat.of().formatHex(md.digest());
        } catch (Exception e) {
            return "";
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}


package com.infraadvisor.service.snapshot;

import com.infraadvisor.domain.InfraTypeCodes;
import com.infraadvisor.dto.AnalyzeDtos;
import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import com.infraadvisor.dto.ResourceDetailSnapshotDtos.SnapshotResponse;
import com.infraadvisor.dto.ResourceDetailSnapshotDtos.SnapshotStatus;
import com.infraadvisor.dto.ResourceDetailSnapshotDtos.TriggeredRuleSnapshot;
import com.infraadvisor.dto.ResourceDetailSnapshotDtos.WinnerRuleSnapshot;
import com.infraadvisor.dto.ResourceSnapshotDtos.RankedFiredRule;
import com.infraadvisor.dto.ResourceSnapshotDtos.ResourceSnapshotBundle;
import com.infraadvisor.dto.ResourceSnapshotDtos.WinnerRuleRow;
import com.infraadvisor.repository.OkdEntityRepository;
import com.infraadvisor.repository.RecommendationRuleRepository;
import com.infraadvisor.repository.VirtualMachineEntityRepository;
import com.infraadvisor.service.AnalysisService;
import com.infraadvisor.service.OkdVmMetricCollectService;
import com.infraadvisor.service.ResourceCardRecommendationPolicy;
import com.infraadvisor.service.ResourceSizingCalculator;
import com.infraadvisor.service.analysis.AnalysisWindowDefaults;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
@Slf4j
public class AnalysisSnapshotService {

    private final AnalysisSnapshotRepository repo;
    private final ResourceAnalysisSnapshotRepository resourceSnapshotRepo;
    private final AnalysisService analysisService;
    private final VirtualMachineEntityRepository virtualMachineEntityRepository;
    private final OkdEntityRepository okdEntityRepository;
    private final RecommendationRuleRepository recommendationRuleRepository;
    private final OkdVmMetricCollectService okdVmMetricCollectService;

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
            if (InfraTypeCodes.VM.equals(infra) && vmId != null) {
                var snap = resourceSnapshotRepo.findLatestByVirtualMachineId(vmId);
                if (snap.isPresent()) {
                    return buildSnapshotResponseFromBundle(snap.get(), null);
                }
            }
            if (InfraTypeCodes.OKD.equals(infra) && okdId != null) {
                var snap = resourceSnapshotRepo.findLatestByOkdId(okdId);
                if (snap.isPresent()) {
                    return buildSnapshotResponseFromBundle(snap.get(), null);
                }
            }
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

        Integer ctResolved = resolveCollectTargetIdForVmOkdEnqueue(infra, vmId, okdId);
        if (ctResolved == null) {
            throw new IllegalStateException(
                    "Не удалось определить collect_target для снапшота: infra_type="
                            + infra
                            + " vm_id="
                            + vmId
                            + " okd_id="
                            + okdId);
        }

        String rulesVersion = computeRulesVersionBestEffort();
        Long runId =
                repo.enqueueRunIfAbsent(
                        infra, vmId, okdId, from, to, productId, environmentId, ctResolved, rulesVersion);
        return new SnapshotResponse(
                SnapshotStatus.QUEUED,
                runId,
                null,
                null,
                rulesVersion,
                ctResolved,
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                null,
                null,
                null,
                from.toString(),
                to.toString());
    }

    /**
     * Снапшот карточки сервиса-контейнера: {@code serviceId} — это {@code monitored_service.id} в
     * {@code analysis_run.container_id} / {@code resource_analysis_snapshot.container_id}.
     *
     * <p>В очередь ставим только {@code okd_container}; для docker/keycloak — только чтение уже сохранённого
     * снэпшота (если появится общий воркер — поведение расширится).
     */
    @Transactional
    public SnapshotResponse getOrEnqueueServiceContainerSnapshot(
            String infraType,
            int serviceId,
            int productId,
            int environmentId,
            Integer collectTargetIdHint,
            String fromTs,
            String toTs) {
        String infra = normalizeInfra(infraType);
        boolean useLatest =
                (fromTs == null || fromTs.isBlank()) && (toTs == null || toTs.isBlank());
        if (useLatest) {
            var snap = resourceSnapshotRepo.findLatestByServiceContainer(serviceId, productId, environmentId);
            if (snap.isPresent()) {
                return buildSnapshotResponseFromBundle(snap.get(), null);
            }
            Long latestId = repo.findLatestReadyRunIdOkdContainer(serviceId);
            if (latestId != null) {
                return buildReadySnapshotResponse(latestId);
            }
        } else {
            OffsetDateTime from = parseTsUtc(fromTs, "from_ts");
            OffsetDateTime to = parseTsUtc(toTs, "to_ts");
            Long readyId = repo.findReadyRunIdOkdContainer(serviceId, from, to);
            if (readyId != null) {
                return buildReadySnapshotResponse(readyId);
            }
        }
        if (!InfraTypeCodes.OKD_CONTAINER.equals(infra)) {
            return new SnapshotResponse(
                    SnapshotStatus.READY,
                    null,
                    null,
                    null,
                    computeRulesVersionBestEffort(),
                    null,
                    List.of(),
                    List.of(),
                    List.of(),
                    Map.of(),
                    null,
                    0.0,
                    false,
                    null,
                    null);
        }
        Integer ctId =
                collectTargetIdHint != null
                        ? collectTargetIdHint
                        : analysisService.resolveOkdContainerCollectTargetId(serviceId, productId, environmentId);
        if (ctId == null) {
            throw new IllegalStateException(
                    "Не найден collect_target для сервиса id="
                            + serviceId
                            + " в продукте id="
                            + productId
                            + " и контуре id="
                            + environmentId);
        }
        OffsetDateTime from =
                useLatest ? AnalysisWindowDefaults.snapshotFromInclusiveUtc() : parseTsUtc(fromTs, "from_ts");
        OffsetDateTime to =
                useLatest ? AnalysisWindowDefaults.snapshotToInclusiveUtc() : parseTsUtc(toTs, "to_ts");
        String rulesVersion = computeRulesVersionBestEffort();
        Long runId =
                repo.enqueueRunIfAbsentOkdContainer(
                        serviceId, ctId, from, to, productId, environmentId, rulesVersion);
        return new SnapshotResponse(
                SnapshotStatus.QUEUED,
                runId,
                null,
                null,
                rulesVersion,
                ctId,
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                null,
                null,
                null,
                from.toString(),
                to.toString());
    }

    private SnapshotResponse buildReadySnapshotResponse(long readyId) {
        var run = repo.loadRun(readyId);
        var params = repo.loadRunParams(readyId);
        Integer ctId = run != null ? run.collectTargetId() : null;
        if (ctId != null) {
            var bundle = resourceSnapshotRepo.loadBundleByCollectTargetId(ctId);
            if (bundle.isPresent()) {
                return buildSnapshotResponseFromBundle(bundle.get(), readyId);
            }
        }
        // Снэпшот в БД ещё не записан (например, только что успешный прогон) — отдаём заголовок из analysis_run.
        String af = params != null && params.fromTs() != null ? params.fromTs().toString() : null;
        String at = params != null && params.toTs() != null ? params.toTs().toString() : null;
        double effLs = run != null && run.loadScore() != null ? run.loadScore() : 0.0;
        boolean hasIssues = run != null && Boolean.TRUE.equals(run.hasIssues());
        return new SnapshotResponse(
                SnapshotStatus.READY,
                readyId,
                null,
                run == null ? null : run.completedAt(),
                run == null ? "" : run.rulesVersion(),
                ctId,
                List.of(),
                List.of(),
                List.of(),
                Map.of(),
                null,
                effLs,
                hasIssues,
                af,
                at);
    }

    private SnapshotResponse buildSnapshotResponseFromBundle(ResourceSnapshotBundle b, Long runId) {
        List<RankedFiredRule> orderedFired = reorderFiredWithWinnersFirst(b.firedRules(), b.winnerRules());
        List<TriggeredRuleSnapshot> tr = new ArrayList<>();
        List<ServiceRecommendation> fired = new ArrayList<>();
        int rank = 1;
        for (RankedFiredRule row : orderedFired) {
            tr.add(new TriggeredRuleSnapshot(rank, row.recommendation()));
            fired.add(row.recommendation());
            rank++;
        }
        List<WinnerRuleSnapshot> wr =
                b.winnerRules().stream()
                        .map(w -> new WinnerRuleSnapshot(w.axis(), w.recommendation()))
                        .toList();
        return new SnapshotResponse(
                SnapshotStatus.READY,
                runId,
                b.snapshotId(),
                b.analyzedAt(),
                b.rulesVersion(),
                b.collectTargetId(),
                fired,
                tr,
                wr,
                b.metricContext(),
                b.sizingRow(),
                b.loadScore(),
                b.hasIssues(),
                b.fromTs() != null ? b.fromTs().toString() : null,
                b.toTs() != null ? b.toTs().toString() : null);
    }

    /**
     * Победители по осям сайзинга (WINNER в БД) — в начале списка FIRED для API карточки: один снэпшот, слева первым
     * идёт то же правило, что и справа в блоке по оси и в дельте.
     *
     * <p>Порядок осей фиксирован: cpu → ram → disk; затем остальные сработавшие — в исходном порядке снэпшота.
     */
    static List<RankedFiredRule> reorderFiredWithWinnersFirst(List<RankedFiredRule> fired, List<WinnerRuleRow> winners) {
        if (fired == null || fired.isEmpty()) {
            return fired == null ? List.of() : List.copyOf(fired);
        }
        if (winners == null || winners.isEmpty()) {
            return List.copyOf(fired);
        }
        Map<Integer, RankedFiredRule> firstFiredRowByRuleId = new LinkedHashMap<>();
        for (RankedFiredRule r : fired) {
            firstFiredRowByRuleId.putIfAbsent(r.recommendation().ruleId(), r);
        }
        List<RankedFiredRule> head = new ArrayList<>();
        Set<Integer> placed = new LinkedHashSet<>();
        List<String> axisOrder = List.of("cpu", "ram", "disk");
        for (String axis : axisOrder) {
            for (WinnerRuleRow w : winners) {
                if (w.axis() == null) {
                    continue;
                }
                if (!axis.equalsIgnoreCase(w.axis().trim())) {
                    continue;
                }
                int ruleId = w.recommendation().ruleId();
                RankedFiredRule hit = firstFiredRowByRuleId.get(ruleId);
                if (hit != null && placed.add(ruleId)) {
                    head.add(hit);
                }
                break;
            }
        }
        List<RankedFiredRule> tail = new ArrayList<>();
        for (RankedFiredRule r : fired) {
            if (!placed.contains(r.recommendation().ruleId())) {
                tail.add(r);
            }
        }
        List<RankedFiredRule> out = new ArrayList<>(head.size() + tail.size());
        out.addAll(head);
        out.addAll(tail);
        return List.copyOf(out);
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
                Integer ct = okdVmMetricCollectService.resolveOrInsertVmCollectTarget(v.getId());
                if (ct == null) {
                    log.warn("enqueueRecompute: пропуск VM id={} — нет collect_target", v.getId());
                    continue;
                }
                repo.enqueueRunForce(
                        InfraTypeCodes.VM, v.getId(), null, from, to, v.getProductId(), v.getEnvironmentId(), ct, rulesVersion);
                queued++;
            }
            for (var o : okdEntityRepository.listForFilters(null, null)) {
                Integer ct = okdVmMetricCollectService.resolveOrInsertOkdCollectTarget(o.getId());
                if (ct == null) {
                    log.warn("enqueueRecompute: пропуск OKD id={} — нет collect_target", o.getId());
                    continue;
                }
                repo.enqueueRunForce(
                        InfraTypeCodes.OKD, null, o.getId(), from, to, o.getProductId(), o.getEnvironmentId(), ct, rulesVersion);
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
                    Integer ct = okdVmMetricCollectService.resolveOrInsertVmCollectTarget(v.getId());
                    if (ct == null) {
                        log.warn("enqueueRecompute: пропуск VM id={} — нет collect_target", v.getId());
                        return 0;
                    }
                    repo.enqueueRunForce(
                            InfraTypeCodes.VM, v.getId(), null, from, to, v.getProductId(), v.getEnvironmentId(), ct, rulesVersion);
                    return 1;
                }
                return 0;
            }
            for (var v : virtualMachineEntityRepository.listForFilters(productId, environmentId)) {
                Integer ct = okdVmMetricCollectService.resolveOrInsertVmCollectTarget(v.getId());
                if (ct == null) {
                    log.warn("enqueueRecompute: пропуск VM id={} — нет collect_target", v.getId());
                    continue;
                }
                repo.enqueueRunForce(
                        InfraTypeCodes.VM, v.getId(), null, from, to, v.getProductId(), v.getEnvironmentId(), ct, rulesVersion);
                queued++;
            }
            return queued;
        }

        // OKD
        if (objectId != null) {
            var o = okdEntityRepository.listForFilters(null, null).stream().filter(x -> objectId.equals(x.getId())).findFirst().orElse(null);
            if (o != null) {
                Integer ct = okdVmMetricCollectService.resolveOrInsertOkdCollectTarget(o.getId());
                if (ct == null) {
                    log.warn("enqueueRecompute: пропуск OKD id={} — нет collect_target", o.getId());
                    return 0;
                }
                repo.enqueueRunForce(
                        InfraTypeCodes.OKD, null, o.getId(), from, to, o.getProductId(), o.getEnvironmentId(), ct, rulesVersion);
                return 1;
            }
            return 0;
        }
        for (var o : okdEntityRepository.listForFilters(productId, environmentId)) {
            Integer ct = okdVmMetricCollectService.resolveOrInsertOkdCollectTarget(o.getId());
            if (ct == null) {
                log.warn("enqueueRecompute: пропуск OKD id={} — нет collect_target", o.getId());
                continue;
            }
            repo.enqueueRunForce(
                    InfraTypeCodes.OKD, null, o.getId(), from, to, o.getProductId(), o.getEnvironmentId(), ct, rulesVersion);
            queued++;
        }
        return queued;
    }

    /** Цель сбора для постановки analysis_run в очередь (одна строка на collect_target в БД). */
    private Integer resolveCollectTargetIdForVmOkdEnqueue(String infra, Integer vmId, Integer okdId) {
        if (InfraTypeCodes.VM.equals(infra) && vmId != null) {
            return okdVmMetricCollectService.resolveOrInsertVmCollectTarget(vmId);
        }
        if (InfraTypeCodes.OKD.equals(infra) && okdId != null) {
            return okdVmMetricCollectService.resolveOrInsertOkdCollectTarget(okdId);
        }
        return null;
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
        AnalysisService.SnapshotSizingAlignment align = analysisService.buildSizingAlignmentFromSnapshot(a);
        ResourceSizingRow sizing = align.sizingRow();
        List<ServiceRecommendation> eff = align.effectiveRecommendationsForSizing();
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

        Integer ct = a.collectTargetId();
        if (ct == null) {
            throw new IllegalStateException("collect_target_id обязателен для сохранения снэпшота, runId=" + runId);
        }
        Map<Integer, Integer> priMap =
                recommendationRuleRepository.findEnabledWithFormula().stream()
                        .collect(
                                Collectors.toMap(
                                        r -> r.getId(),
                                        r -> r.getPriority() == null ? 100 : r.getPriority(),
                                        (x, y) -> x));
        List<ServiceRecommendation> firedOrdered = List.of();
        if (ResourceCardRecommendationPolicy.hasMaterialSizingChange(sizing)) {
            firedOrdered =
                    a.recommendations().stream()
                            .sorted(
                                    Comparator.comparingInt(
                                                    (ServiceRecommendation r) ->
                                                            priMap.getOrDefault(r.ruleId(), Integer.MAX_VALUE))
                                            .thenComparingInt(ServiceRecommendation::ruleId))
                            .toList();
        }
        Map<String, ServiceRecommendation> winners = new LinkedHashMap<>();
        Map<String, ServiceRecommendation> winMap = ResourceSizingCalculator.sizingWinnersMap(eff);
        for (String ax : List.of("cpu", "ram", "disk")) {
            if (!ResourceCardRecommendationPolicy.hasNonZeroAxisDelta(sizing, ax)) {
                continue;
            }
            ServiceRecommendation w = winMap.get(ax);
            if (w != null) {
                winners.put(ax, w);
            }
        }
        Map<String, Double> metricCtx = new LinkedHashMap<>();
        for (var e : a.ctx().entrySet()) {
            if (e.getKey() != null && e.getValue() != null && Double.isFinite(e.getValue())) {
                metricCtx.put(e.getKey(), e.getValue());
            }
        }
        String rulesVer = computeRulesVersionBestEffort();
        resourceSnapshotRepo.replaceSnapshot(
                ct,
                infra,
                vmId,
                okdId,
                containerId,
                productId,
                environmentId,
                from,
                to,
                metricCtx,
                sizing,
                effLoad,
                effIssues,
                rulesVer,
                firedOrdered,
                winners);
        repo.updateRunComputedFields(
                runId,
                a.collectTargetId(),
                effLoad,
                effIssues,
                rulesVer,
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


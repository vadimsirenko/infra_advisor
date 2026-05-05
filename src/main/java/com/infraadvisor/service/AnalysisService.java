package com.infraadvisor.service;

import com.infraadvisor.domain.InfraTypeCodes;
import com.infraadvisor.domain.MonitoredService;
import com.infraadvisor.domain.RecommendationRule;
import com.infraadvisor.service.analysis.AnalysisContextBatchLoader;
import com.infraadvisor.service.analysis.AnalysisContextBatchLoader.PecContext;
import com.infraadvisor.service.analysis.AnalysisMetricsAggregationLoader;
import com.infraadvisor.service.analysis.AnalysisMetricsAggregationLoader.AggRow;
import com.infraadvisor.dto.AnalyzeDtos.AnalyzeRequest;
import com.infraadvisor.dto.AnalyzeDtos.FormulaContextEntry;
import com.infraadvisor.dto.AnalyzeDtos.ResourceAnalysisResult;
import com.infraadvisor.dto.AnalyzeDtos.ServiceAnalysisResult;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import com.infraadvisor.repository.MonitoredServiceRepository;
import com.infraadvisor.repository.RecommendationRuleRepository;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Slf4j
public class AnalysisService {

    private static final Map<String, String> STATUS_LABELS =
            Map.ofEntries(
                    Map.entry("add_cpu", "Требуется увеличить CPU"),
                    Map.entry("reduce_cpu", "Можно снизить CPU"),
                    Map.entry("add_ram", "Требуется увеличить RAM"),
                    Map.entry("reduce_ram", "Можно снизить RAM"),
                    Map.entry("expand_disk", "Требуется расширить диск"),
                    Map.entry("ok", "Норма"),
                    Map.entry("overload", "Перегрузка"),
                    Map.entry("underload", "Недозагрузка"));

    private final MonitoredServiceRepository monitoredServiceRepository;
    private final RecommendationRuleRepository recommendationRuleRepository;
    private final AnalysisMetricsAggregationLoader metricsAggregationLoader;
    private final AnalysisContextBatchLoader contextBatchLoader;

    public AnalysisService(
            MonitoredServiceRepository monitoredServiceRepository,
            RecommendationRuleRepository recommendationRuleRepository,
            AnalysisMetricsAggregationLoader metricsAggregationLoader,
            AnalysisContextBatchLoader contextBatchLoader) {
        this.monitoredServiceRepository = monitoredServiceRepository;
        this.recommendationRuleRepository = recommendationRuleRepository;
        this.metricsAggregationLoader = metricsAggregationLoader;
        this.contextBatchLoader = contextBatchLoader;
    }

    @Transactional(readOnly = true)
    public List<ServiceAnalysisResult> analyze(AnalyzeRequest req) {
        long startedAt = System.nanoTime();
        Instant from = parseAnalyzeInstant(req.fromTs(), "from_ts");
        Instant to = parseAnalyzeInstant(req.toTs(), "to_ts");

        List<MonitoredService> services;
        if (req.serviceId() != null) {
            services =
                    monitoredServiceRepository
                            .findById(req.serviceId())
                            .map(List::of)
                            .orElse(List.of());
        } else if (InfraTypeCodes.KEYCLOAK.equals(req.infraType())) {
            services = monitoredServiceRepository.findWithKeycloakCollectConfig();
        } else {
            String cat = req.infraType();
            if (InfraTypeCodes.OKD.equals(cat)) {
                cat = InfraTypeCodes.OKD_CONTAINER;
            }
            services =
                    monitoredServiceRepository.findLinkedViaOkdPec(
                            req.productId(), req.environmentId(), cat);
        }

        if (services.isEmpty()) {
            return List.of();
        }

        List<Integer> serviceIds = services.stream().map(MonitoredService::getId).toList();
        List<AggRow> aggRows = metricsAggregationLoader.loadAggregated(from, to, serviceIds);
        Map<Integer, PecContext> pecByServiceId = contextBatchLoader.loadPecContextBatch(serviceIds);
        Map<Integer, String> inferredInfraByServiceId = contextBatchLoader.inferInfraTypeBatch(serviceIds);

        Map<Integer, Map<String, Double>> aggBySvc = new HashMap<>();
        for (AggRow r : aggRows) {
            if (r.aggValue() == null) {
                continue;
            }
            aggBySvc.computeIfAbsent(r.serviceId(), k -> new HashMap<>()).put(r.metricCode(), r.aggValue());
        }

        List<RecommendationRule> rules = recommendationRuleRepository.findEnabledWithFormula();
        List<ServiceAnalysisResult> results = new ArrayList<>();

        for (MonitoredService svc : services) {
            List<ServiceRecommendation> recs = new ArrayList<>();
            double loadScore = 0.0;
            Map<String, Double> ctx = aggBySvc.getOrDefault(svc.getId(), Map.of());
            String svcInfra =
                    (req.infraType() != null && !req.infraType().isBlank())
                            ? req.infraType()
                            : inferredInfraByServiceId.get(svc.getId());

            for (RecommendationRule rule : rules) {
                if (rule.getFormula() == null || rule.getFormula().isBlank()) {
                    continue;
                }
                if (svcInfra == null) {
                    continue;
                }
                if (!ruleInfraMatchesService(rule.getInfraType(), svcInfra)) {
                    continue;
                }
                FormulaEvaluator.Result fr = FormulaEvaluator.evaluate(rule.getFormula(), ctx);
                if (!fr.fired()) {
                    continue;
                }
                var used = FormulaEvaluator.extractVars(rule.getFormula());
                List<FormulaContextEntry> fctx = new ArrayList<>();
                for (String k : used) {
                    if (ctx.containsKey(k)) {
                        fctx.add(new FormulaContextEntry(k, round6(ctx.get(k))));
                    }
                }
                String desc =
                        rule.getDescription() != null && !rule.getDescription().isBlank()
                                ? rule.getDescription()
                                : STATUS_LABELS.getOrDefault(rule.getResultStatus(), "");
                recs.add(
                        new ServiceRecommendation(
                                rule.getId(),
                                rule.getName(),
                                rule.getResultStatus(),
                                desc,
                                rule.getFormula(),
                                fctx));
                int prio = rule.getPriority() == null ? 100 : rule.getPriority();
                loadScore += (101.0 - Math.min(prio, 100)) / 100.0;
            }

            recs.sort(Comparator.comparingInt(ServiceRecommendation::ruleId));

            PecContext pec = pecByServiceId.getOrDefault(svc.getId(), new PecContext(null, null));
            results.add(
                    new ServiceAnalysisResult(
                            svc.getId(),
                            svc.getCode(),
                            svc.getName(),
                            svcInfra != null ? svcInfra : "unknown",
                            pec.productId(),
                            pec.environmentId(),
                            recs,
                            Math.round(loadScore * 1000.0) / 1000.0,
                            !recs.isEmpty()));
        }

        results.sort(
                Comparator.comparing((ServiceAnalysisResult r) -> !r.hasIssues())
                        .thenComparing(ServiceAnalysisResult::loadScore)
                        .reversed());
        long ms = (System.nanoTime() - startedAt) / 1_000_000;
        log.info(
                "analyze done in {} ms (services={}, infraType={}, productId={}, environmentId={}, serviceId={})",
                ms,
                services.size(),
                req.infraType(),
                req.productId(),
                req.environmentId(),
                req.serviceId());
        return results;
    }

    @Transactional(readOnly = true)
    public ResourceAnalysisResult analyzeResource(AnalyzeRequest req) {
        long startedAt = System.nanoTime();
        Instant from = parseAnalyzeInstant(req.fromTs(), "from_ts");
        Instant to = parseAnalyzeInstant(req.toTs(), "to_ts");
        String infra = req.infraType() != null ? req.infraType().trim().toLowerCase() : "";
        if (!InfraTypeCodes.OKD.equals(infra) && !InfraTypeCodes.VM.equals(infra)) {
            throw new IllegalArgumentException("analyze-resource поддерживает только infra_type=okd или vm");
        }

        Integer ctId = req.collectTargetId();
        Integer okdId = req.okdId();
        Integer vmId = req.virtualMachineId();
        if (ctId == null) {
            ctId = contextBatchLoader.resolveCollectTargetIdForResource(infra, okdId, vmId);
        }
        if (ctId == null) {
            long ms = (System.nanoTime() - startedAt) / 1_000_000;
            log.info(
                    "analyze-resource done in {} ms (infraType={}, okdId={}, vmId={}, collectTargetId=null)",
                    ms,
                    infra,
                    okdId,
                    vmId);
            return new ResourceAnalysisResult(infra, okdId, vmId, null, List.of(), 0.0, false);
        }

        Map<String, Double> ctx = metricsAggregationLoader.loadAggregatedForCollectTarget(from, to, ctId, infra);
        List<RecommendationRule> rules = recommendationRuleRepository.findEnabledWithFormula();
        List<ServiceRecommendation> recs = new ArrayList<>();
        double loadScore = 0.0;
        for (RecommendationRule rule : rules) {
            if (rule.getFormula() == null || rule.getFormula().isBlank()) continue;
            if (!ruleInfraMatchesService(rule.getInfraType(), infra)) continue;
            FormulaEvaluator.Result fr = FormulaEvaluator.evaluate(rule.getFormula(), ctx);
            if (!fr.fired()) continue;
            var used = FormulaEvaluator.extractVars(rule.getFormula());
            List<FormulaContextEntry> fctx = new ArrayList<>();
            for (String k : used) {
                if (ctx.containsKey(k)) {
                    fctx.add(new FormulaContextEntry(k, round6(ctx.get(k))));
                }
            }
            String desc =
                    rule.getDescription() != null && !rule.getDescription().isBlank()
                            ? rule.getDescription()
                            : STATUS_LABELS.getOrDefault(rule.getResultStatus(), "");
            recs.add(new ServiceRecommendation(rule.getId(), rule.getName(), rule.getResultStatus(), desc, rule.getFormula(), fctx));
            int prio = rule.getPriority() == null ? 100 : rule.getPriority();
            loadScore += (101.0 - Math.min(prio, 100)) / 100.0;
        }
        recs.sort(Comparator.comparingInt(ServiceRecommendation::ruleId));
        long ms = (System.nanoTime() - startedAt) / 1_000_000;
        log.info(
                "analyze-resource done in {} ms (infraType={}, okdId={}, vmId={}, collectTargetId={}, recs={})",
                ms,
                infra,
                okdId,
                vmId,
                ctId,
                recs.size());
        return new ResourceAnalysisResult(
                infra,
                okdId,
                vmId,
                ctId,
                recs,
                Math.round(loadScore * 1000.0) / 1000.0,
                !recs.isEmpty());
    }

    private static double round6(double v) {
        return Math.round(v * 1_000_000.0) / 1_000_000.0;
    }

    /**
     * Правила с метриками контейнера ({@code CPU_USAGE}, …) относятся к {@code okd_container}. В seed
     * исторически был {@code okd} — считаем эквивалентным для матчинга (данные /analyze только у
     * контейнерных целей). Для {@code analyze-resource} с {@code infra=okd} контекст без контейнерных
     * метрик — такие формулы просто не сработают (нет значений в ctx).
     */
    static boolean ruleInfraMatchesService(String ruleInfra, String serviceInfra) {
        if (ruleInfra == null || serviceInfra == null) {
            return false;
        }
        if (java.util.Objects.equals(ruleInfra, serviceInfra)) {
            return true;
        }
        return InfraTypeCodes.OKD.equals(ruleInfra) && InfraTypeCodes.OKD_CONTAINER.equals(serviceInfra);
    }

    /**
     * UI шлёт {@code YYYY-MM-DDTHH:mm:ss} без зоны. {@link Instant#parse} такое не принимает —
     * интерпретируем как UTC (как раньше в Python с ISO-строкой «наивной» даты).
     */
    private static Instant parseAnalyzeInstant(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(field + " обязателен");
        }
        String s = raw.trim();
        try {
            return Instant.parse(s);
        } catch (DateTimeParseException ignored) {
            // fall through
        }
        try {
            return OffsetDateTime.parse(s).toInstant();
        } catch (DateTimeParseException ignored) {
            // fall through
        }
        try {
            return LocalDateTime.parse(s, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                    .atOffset(ZoneOffset.UTC)
                    .toInstant();
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException(
                    field
                            + ": ожидается ISO-8601 (например 2026-04-01T00:00:00Z или "
                            + "2026-04-01T00:00:00)");
        }
    }

}

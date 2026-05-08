package com.infraadvisor.service;

import com.infraadvisor.domain.Application;
import com.infraadvisor.domain.InfraTypeCodes;
import com.infraadvisor.domain.MonitoredService;
import com.infraadvisor.domain.RecommendationRule;
import com.infraadvisor.service.analysis.AnalysisContextBatchLoader;
import com.infraadvisor.service.analysis.AnalysisContextBatchLoader.PecContext;
import com.infraadvisor.service.analysis.AnalysisMetricsAggregationLoader;
import com.infraadvisor.service.analysis.AnalysisMetricsAggregationLoader.AggRow;
import com.infraadvisor.service.analysis.AnalysisWindowAggregationLoader;
import com.infraadvisor.service.analysis.AnalysisWindowAggregationLoader.WindowReq;
import com.infraadvisor.service.analysis.AnalysisWindowAggregationLoader.WindowValue;
import com.infraadvisor.service.analysis.VmRuleContextEnricher;
import com.infraadvisor.dto.AnalyzeDtos.AnalyzeRequest;
import com.infraadvisor.dto.AnalyzeDtos.FormulaContextEntry;
import com.infraadvisor.dto.AnalyzeDtos.ResourceAnalysisResult;
import com.infraadvisor.dto.AnalyzeDtos.ResourceManagementRequest;
import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceAnalysisResult;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import com.infraadvisor.repository.MonitoredServiceRepository;
import com.infraadvisor.repository.OkdEntityRepository;
import com.infraadvisor.repository.ProductRepository;
import com.infraadvisor.repository.RecommendationRuleRepository;
import com.infraadvisor.repository.RuleThresholdRepository;
import com.infraadvisor.repository.VirtualMachineEntityRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
                    Map.entry("plan_disk_shrink", "Уменьшить диск (следующий цикл)"),
                    Map.entry("gate", "Проверка перед изменением ресурса (gate)"),
                    Map.entry("ok", "Норма"),
                    Map.entry("overload", "Перегрузка"),
                    Map.entry("underload", "Недозагрузка"));

    private static final Set<String> VM_GATE_CODES = Set.of("R-VM-GATE-STEAL", "R-VM-GATE-DISK");
    private static final Set<String> VM_DOWNSIZE_CODES =
            Set.of("R-VM-CPU-DOWN-01", "R-VM-RAM-DOWN-01", "R-VM-DISK-DOWN-01");
    private static final Set<String> DOWNSIZE_STATUSES = Set.of("reduce_cpu", "reduce_ram", "plan_disk_shrink");
    private static final String BLOCK_DATA_INCOMPLETE = "R-DATA-INCOMPLETE";

    private final MonitoredServiceRepository monitoredServiceRepository;
    private final RecommendationRuleRepository recommendationRuleRepository;
    private final RuleThresholdRepository ruleThresholdRepository;
    private final AnalysisMetricsAggregationLoader metricsAggregationLoader;
    private final AnalysisWindowAggregationLoader windowAggregationLoader;
    private final AnalysisContextBatchLoader contextBatchLoader;
    private final VmRuleContextEnricher vmRuleContextEnricher;
    private final ProductRepository productRepository;
    private final OkdEntityRepository okdEntityRepository;
    private final VirtualMachineEntityRepository virtualMachineEntityRepository;
    private final TagLinkService tagLinkService;

    public AnalysisService(
            MonitoredServiceRepository monitoredServiceRepository,
            RecommendationRuleRepository recommendationRuleRepository,
            RuleThresholdRepository ruleThresholdRepository,
            AnalysisMetricsAggregationLoader metricsAggregationLoader,
            AnalysisWindowAggregationLoader windowAggregationLoader,
            AnalysisContextBatchLoader contextBatchLoader,
            VmRuleContextEnricher vmRuleContextEnricher,
            ProductRepository productRepository,
            OkdEntityRepository okdEntityRepository,
            VirtualMachineEntityRepository virtualMachineEntityRepository,
            TagLinkService tagLinkService) {
        this.monitoredServiceRepository = monitoredServiceRepository;
        this.recommendationRuleRepository = recommendationRuleRepository;
        this.ruleThresholdRepository = ruleThresholdRepository;
        this.metricsAggregationLoader = metricsAggregationLoader;
        this.windowAggregationLoader = windowAggregationLoader;
        this.contextBatchLoader = contextBatchLoader;
        this.vmRuleContextEnricher = vmRuleContextEnricher;
        this.productRepository = productRepository;
        this.okdEntityRepository = okdEntityRepository;
        this.virtualMachineEntityRepository = virtualMachineEntityRepository;
        this.tagLinkService = tagLinkService;
    }

    private record CollectTargetAnalysis(
            String infra,
            Integer okdId,
            Integer vmId,
            Integer collectTargetId,
            Map<String, Double> ctx,
            List<ServiceRecommendation> recs,
            double loadScore) {}

    private static final Pattern WINDOW_FUNC =
            Pattern.compile("\\b(max|min|avg|last)_w(1|7|14|30|60|90)\\s*\\(\\s*([A-Za-z0-9_]+)\\s*\\)");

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
        Map<Integer, Set<String>> ruleTagsById = new HashMap<>();
        for (RecommendationRule r : rules) {
            ruleTagsById.put(r.getId(), new HashSet<>(tagLinkService.ruleTags(r.getId())));
        }
        Map<String, Double> thresholds = loadThresholdContext();
        // Окна правил v2 считаем по "суткам" метрики (metric_date). Чтобы не ловить сдвиги на границе дня,
        // фиксируем трактовку суток как UTC (как и в агрегациях VM/OKD по metric_date).
        LocalDate endDay = to.atZone(ZoneOffset.UTC).toLocalDate();
        // Оконные контексты: собираем по всем правилам (okd_container), но маппим уже на конкретный сервис.
        Map<Integer, Map<String, WindowValue>> windowBySvc =
                windowAggregationLoader.loadForContainers(endDay, serviceIds, collectWindowReqs(rules));
        List<ServiceAnalysisResult> results = new ArrayList<>();

        for (MonitoredService svc : services) {
            List<ServiceRecommendation> recs = new ArrayList<>();
            double loadScore = 0.0;
            Map<String, Double> ctx = new HashMap<>(aggBySvc.getOrDefault(svc.getId(), Map.of()));
            ctx.putAll(thresholds);
            Map<String, WindowValue> wctx = windowBySvc.getOrDefault(svc.getId(), Map.of());
            for (var e : wctx.entrySet()) {
                if (e.getKey() != null && e.getValue() != null && e.getValue().value() != null) {
                    ctx.put(e.getKey(), e.getValue().value());
                }
            }
            String svcInfra =
                    (req.infraType() != null && !req.infraType().isBlank())
                            ? req.infraType()
                            : inferredInfraByServiceId.get(svc.getId());
            Set<String> svcTags = new HashSet<>(tagLinkService.containerTags(svc.getId()));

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
                if (!tagsIntersect(svcTags, ruleTagsById.getOrDefault(rule.getId(), Set.of()))) {
                    continue;
                }
                String preparedFormula = prepareWindowVars(rule.getFormula());
                FormulaEvaluator.Result fr = FormulaEvaluator.evaluate(preparedFormula, ctx);
                if (!fr.fired()) {
                    continue;
                }
                var used = FormulaEvaluator.extractVars(preparedFormula);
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
                Coverage cov = coverageForFormula(preparedFormula, wctx);
                recs.add(
                        buildServiceRecommendation(
                                rule, desc, preparedFormula, fctx, cov.confidence(), cov.daysPresent(), cov.daysNeeded()));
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
        CollectTargetAnalysis b = analyzeCollectTarget(req);
        long ms = (System.nanoTime() - startedAt) / 1_000_000;
        log.info(
                "analyze-resource done in {} ms (infraType={}, okdId={}, vmId={}, collectTargetId={}, recs={})",
                ms,
                b.infra(),
                b.okdId(),
                b.vmId(),
                b.collectTargetId(),
                b.recs().size());
        return new ResourceAnalysisResult(
                b.infra(),
                b.okdId(),
                b.vmId(),
                b.collectTargetId(),
                b.recs(),
                Math.round(b.loadScore() * 1000.0) / 1000.0,
                !b.recs().isEmpty());
    }

    /**
     * Таблица As-Is / To-Be. {@code product_id} / {@code environment_id} необязательны (null = все продукты /
     * все контуры в рамках выбранного продукта). Список типов инфры null = все типы.
     */
    @Transactional(readOnly = true)
    public List<ResourceSizingRow> resourceManagement(ResourceManagementRequest req) {
        Instant from = parseAnalyzeInstant(req.fromTs(), "from_ts");
        Instant to = parseAnalyzeInstant(req.toTs(), "to_ts");
        boolean onlyWithRecommendations =
                req.onlyWithRecommendations() == null || req.onlyWithRecommendations();

        Set<String> effectiveInfra = normalizeInfraFilter(req.infraTypes());

        Map<Integer, Application> products =
                productRepository.findAll().stream().collect(Collectors.toMap(Application::getId, p -> p, (a, b) -> a));

        List<ScoredSizingRow> acc = new ArrayList<>();
        Integer pid = req.productId();
        Integer eid = req.environmentId();

        List<String> serviceInfras = List.of(InfraTypeCodes.OKD_CONTAINER, InfraTypeCodes.DOCKER, InfraTypeCodes.KEYCLOAK);
        List<String> selectedService = serviceInfras.stream().filter(effectiveInfra::contains).toList();
        if (!selectedService.isEmpty()) {
            String cat =
                    selectedService.size() == 1
                            ? selectedService.get(0)
                            : null;
            if (InfraTypeCodes.OKD.equals(cat)) {
                cat = InfraTypeCodes.OKD_CONTAINER;
            }
            List<MonitoredService> services = monitoredServiceRepository.findLinkedViaOkdPec(pid, eid, cat);
            if (!services.isEmpty()) {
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
                Map<String, Double> thresholds = loadThresholdContext();
                // См. комментарий в analyze(): окна по суткам считаем в UTC.
                LocalDate endDay = to.atZone(ZoneOffset.UTC).toLocalDate();
                Map<Integer, Map<String, WindowValue>> windowBySvc =
                        windowAggregationLoader.loadForContainers(endDay, serviceIds, collectWindowReqs(rules));

                for (MonitoredService svc : services) {
                    List<ServiceRecommendation> recs = new ArrayList<>();
                    double loadScore = 0.0;
                    Map<String, Double> ctx = new HashMap<>(aggBySvc.getOrDefault(svc.getId(), Map.of()));
                    ctx.putAll(thresholds);
                    Map<String, WindowValue> wctx = windowBySvc.getOrDefault(svc.getId(), Map.of());
                    for (var e : wctx.entrySet()) {
                        if (e.getKey() != null && e.getValue() != null && e.getValue().value() != null) {
                            ctx.put(e.getKey(), e.getValue().value());
                        }
                    }
                    String svcInfra =
                            cat != null && !cat.isBlank()
                                    ? cat
                                    : inferredInfraByServiceId.get(svc.getId());
                    if (svcInfra == null || !effectiveInfra.contains(svcInfra.toLowerCase(Locale.ROOT))) {
                        continue;
                    }

                    for (RecommendationRule rule : rules) {
                        if (rule.getFormula() == null || rule.getFormula().isBlank()) {
                            continue;
                        }
                        if (!ruleInfraMatchesService(rule.getInfraType(), svcInfra)) {
                            continue;
                        }
                        String preparedFormula = prepareWindowVars(rule.getFormula());
                        FormulaEvaluator.Result fr = FormulaEvaluator.evaluate(preparedFormula, ctx);
                        if (!fr.fired()) {
                            continue;
                        }
                        var used = FormulaEvaluator.extractVars(preparedFormula);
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
                        Coverage cov = coverageForFormula(preparedFormula, wctx);
                        recs.add(
                                buildServiceRecommendation(
                                        rule,
                                        desc,
                                        preparedFormula,
                                        fctx,
                                        cov.confidence(),
                                        cov.daysPresent(),
                                        cov.daysNeeded()));
                        int prio = rule.getPriority() == null ? 100 : rule.getPriority();
                        loadScore += (101.0 - Math.min(prio, 100)) / 100.0;
                    }
                    recs.sort(Comparator.comparingInt(ServiceRecommendation::ruleId));

                    PecContext pec = pecByServiceId.getOrDefault(svc.getId(), new PecContext(null, null));
                    Application app = pec.productId() != null ? products.get(pec.productId()) : null;
                    String pcode = app != null ? app.getCode() : String.valueOf(pec.productId());
                    String pname = app != null ? app.getName() : "—";
                    ResourceSizingRow row =
                            ResourceSizingCalculator.okdContainer(
                                    ctx,
                                    recs,
                                    pcode,
                                    pname,
                                    pec.environmentId(),
                                    containerResourceTypeLabel(svcInfra),
                                    svc.getName() != null && !svc.getName().isBlank() ? svc.getName() : svc.getCode(),
                                    svc.getId());
                    acc.add(new ScoredSizingRow(row, loadScore, !recs.isEmpty()));
                }
            }
        }

        if (effectiveInfra.contains(InfraTypeCodes.OKD)) {
            for (OkdEntityRepository.OkdListRow o : okdEntityRepository.listForFilters(pid, eid)) {
                CollectTargetAnalysis b =
                        analyzeCollectTarget(
                                new AnalyzeRequest(
                                        req.fromTs(),
                                        req.toTs(),
                                        null,
                                        null,
                                        null,
                                        InfraTypeCodes.OKD,
                                        o.getId(),
                                        null,
                                        null));
                Application app = products.get(o.getProductId());
                String pcode = app != null ? app.getCode() : String.valueOf(o.getProductId());
                String pname = app != null ? app.getName() : "—";
                ResourceSizingRow row =
                        ResourceSizingCalculator.okdNamespace(
                                b.ctx(),
                                b.recs(),
                                pcode,
                                pname,
                                o.getEnvironmentId(),
                                o.getNamespace() != null ? o.getNamespace() : "—",
                                o.getId());
                acc.add(new ScoredSizingRow(row, b.loadScore(), !b.recs().isEmpty()));
            }
        }

        if (effectiveInfra.contains(InfraTypeCodes.VM)) {
            for (VirtualMachineEntityRepository.VmListRow v :
                    virtualMachineEntityRepository.listForFilters(pid, eid)) {
                CollectTargetAnalysis b =
                        analyzeCollectTarget(
                                new AnalyzeRequest(
                                        req.fromTs(),
                                        req.toTs(),
                                        null,
                                        null,
                                        null,
                                        InfraTypeCodes.VM,
                                        null,
                                        v.getId(),
                                        null));
                Application app = products.get(v.getProductId());
                String pcode = app != null ? app.getCode() : String.valueOf(v.getProductId());
                String pname = app != null ? app.getName() : "—";
                String rname =
                        (v.getHostName() != null && !v.getHostName().isBlank())
                                ? v.getHostName()
                                : (v.getIp() != null ? v.getIp() : "VM");
                ResourceSizingRow row =
                        ResourceSizingCalculator.virtualMachine(
                                b.ctx(), b.recs(), pcode, pname, v.getEnvironmentId(), rname, v.getId());
                acc.add(new ScoredSizingRow(row, b.loadScore(), !b.recs().isEmpty()));
            }
        }

        List<ScoredSizingRow> filtered =
                onlyWithRecommendations
                        ? acc.stream().filter(s -> s.hasRecommendations()).toList()
                        : acc;
        filtered = new ArrayList<>(filtered);
        filtered.sort(
                Comparator.comparing((ScoredSizingRow s) -> !s.hasRecommendations())
                        .thenComparing(ScoredSizingRow::loadScore, Comparator.reverseOrder()));
        return filtered.stream().map(ScoredSizingRow::row).toList();
    }

    private record ScoredSizingRow(ResourceSizingRow row, double loadScore, boolean hasRecommendations) {}

    private static String containerResourceTypeLabel(String infra) {
        if (infra == null) {
            return "Контейнер";
        }
        String k = infra.toLowerCase(Locale.ROOT);
        if (InfraTypeCodes.DOCKER.equals(k)) {
            return "Docker";
        }
        if (InfraTypeCodes.KEYCLOAK.equals(k)) {
            return "Keycloak";
        }
        return "Контейнер OKD";
    }

    private static Set<String> normalizeInfraFilter(List<String> infraTypes) {
        if (infraTypes == null || infraTypes.isEmpty()) {
            return Set.of(
                    InfraTypeCodes.OKD,
                    InfraTypeCodes.VM,
                    InfraTypeCodes.OKD_CONTAINER,
                    InfraTypeCodes.DOCKER,
                    InfraTypeCodes.KEYCLOAK);
        }
        Set<String> out = new HashSet<>();
        for (String s : infraTypes) {
            if (s == null || s.isBlank()) {
                continue;
            }
            String k = s.trim().toLowerCase(Locale.ROOT);
            if (InfraTypeCodes.OKD.equals(k)) {
                out.add(InfraTypeCodes.OKD);
            } else if (InfraTypeCodes.VM.equals(k)) {
                out.add(InfraTypeCodes.VM);
            } else if (InfraTypeCodes.OKD_CONTAINER.equals(k)) {
                out.add(InfraTypeCodes.OKD_CONTAINER);
            } else if (InfraTypeCodes.DOCKER.equals(k)) {
                out.add(InfraTypeCodes.DOCKER);
            } else if (InfraTypeCodes.KEYCLOAK.equals(k)) {
                out.add(InfraTypeCodes.KEYCLOAK);
            }
        }
        return out.isEmpty()
                ? Set.of(
                        InfraTypeCodes.OKD,
                        InfraTypeCodes.VM,
                        InfraTypeCodes.OKD_CONTAINER,
                        InfraTypeCodes.DOCKER,
                        InfraTypeCodes.KEYCLOAK)
                : out;
    }

    private CollectTargetAnalysis analyzeCollectTarget(AnalyzeRequest req) {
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
            return new CollectTargetAnalysis(infra, okdId, vmId, null, Map.of(), List.of(), 0.0);
        }

        Map<String, Double> ctx =
                new HashMap<>(metricsAggregationLoader.loadAggregatedForCollectTarget(from, to, ctId, infra));
        ctx.putAll(loadThresholdContext());
        // См. комментарий выше: окна по суткам считаем в UTC.
        LocalDate endDay = to.atZone(ZoneOffset.UTC).toLocalDate();
        List<RecommendationRule> allRules = recommendationRuleRepository.findEnabledWithFormula();
        Map<Integer, Set<String>> ruleTagsById = new HashMap<>();
        for (RecommendationRule r : allRules) {
            ruleTagsById.put(r.getId(), new HashSet<>(tagLinkService.ruleTags(r.getId())));
        }
        Set<String> resourceTags =
                InfraTypeCodes.OKD.equals(infra)
                        ? new HashSet<>(tagLinkService.okdTags(okdId != null ? okdId : -1))
                        : new HashSet<>(tagLinkService.vmTags(vmId != null ? vmId : -1));
        List<RecommendationRule> rules =
                allRules.stream()
                        .filter(r -> r.getFormula() != null && !r.getFormula().isBlank())
                        .filter(r -> ruleInfraMatchesService(r.getInfraType(), infra))
                        .filter(r -> tagsIntersect(resourceTags, ruleTagsById.getOrDefault(r.getId(), Set.of())))
                        .toList();
        List<WindowReq> windowReqs = new ArrayList<>(collectWindowReqs(rules));
        // UI показывает «как считали» не только по переменным из формулы, но и по справочным агрегатам
        // (например MemUsed_peak_30d = VM_MEM_USED__MAX__W30). Если правило не использует такую переменную,
        // она не попадёт в wctx и в formula_context будет null. Добавляем нужные окна принудительно.
        if (InfraTypeCodes.VM.equals(infra)) {
            windowReqs.add(new WindowReq("VM_MEM_USED", 30, AnalysisWindowAggregationLoader.Agg.MAX, "VM_MEM_USED__MAX__W30"));
            windowReqs.add(new WindowReq("VM_MEM_TOTAL", 30, AnalysisWindowAggregationLoader.Agg.MAX, "VM_MEM_TOTAL__MAX__W30"));
        }

        Map<String, WindowValue> wctx =
                windowAggregationLoader.loadForCollectTarget(endDay, ctId, infra, windowReqs);
        for (var e : wctx.entrySet()) {
            if (e.getKey() != null && e.getValue() != null && e.getValue().value() != null) {
                ctx.put(e.getKey(), e.getValue().value());
            }
        }
        if (InfraTypeCodes.VM.equals(infra)) {
            vmRuleContextEnricher.enrich(endDay, ctId, ctx, wctx);
        }
        List<ServiceRecommendation> recs = new ArrayList<>();
        double loadScore = 0.0;
        for (RecommendationRule rule : rules) {
            String preparedFormula = prepareWindowVars(rule.getFormula());
            FormulaEvaluator.Result fr = FormulaEvaluator.evaluate(preparedFormula, ctx);
            if (!fr.fired()) continue;
            var used = FormulaEvaluator.extractVars(preparedFormula);
            List<FormulaContextEntry> fctx = new ArrayList<>();
            for (String k : used) {
                if (ctx.containsKey(k)) {
                    fctx.add(new FormulaContextEntry(k, round6(ctx.get(k))));
                }
            }
            // Для UI-объяснений иногда нужны «справочные» переменные, которые не входят в формулу.
            // Например, MemUsed_peak_30d = VM_MEM_USED__MAX__W30 нужен для вывода "как считали" по RAM.
            if (InfraTypeCodes.VM.equals(infra) && "R-VM-RAM-UP-01".equals(rule.getMethodologyCode())) {
                for (String extra : List.of("VM_MEM_USED__MAX__W30", "VM_MEM_TOTAL__MAX__W30")) {
                    if (used.contains(extra)) continue;
                    if (!ctx.containsKey(extra)) continue;
                    fctx.add(new FormulaContextEntry(extra, round6(ctx.get(extra))));
                }
            }
            String desc =
                    rule.getDescription() != null && !rule.getDescription().isBlank()
                            ? rule.getDescription()
                            : STATUS_LABELS.getOrDefault(rule.getResultStatus(), "");
            Coverage cov = coverageForFormula(preparedFormula, wctx);
            recs.add(
                    buildServiceRecommendation(
                            rule, desc, preparedFormula, fctx, cov.confidence(), cov.daysPresent(), cov.daysNeeded()));
            int prio = rule.getPriority() == null ? 100 : rule.getPriority();
            loadScore += (101.0 - Math.min(prio, 100)) / 100.0;
        }
        recs.sort(Comparator.comparingInt(ServiceRecommendation::ruleId));
        if (InfraTypeCodes.VM.equals(infra)) {
            recs = applyVmGateBlocking(recs);
        }
        return new CollectTargetAnalysis(infra, okdId, vmId, ctId, ctx, recs, loadScore);
    }

    static boolean tagsIntersect(Set<String> a, Set<String> b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) {
            return false;
        }
        for (String x : a) {
            if (b.contains(x)) {
                return true;
            }
        }
        return false;
    }

    private static double round6(double v) {
        return Math.round(v * 1_000_000.0) / 1_000_000.0;
    }

    private static ServiceRecommendation buildServiceRecommendation(
            RecommendationRule rule,
            String desc,
            String preparedFormula,
            List<FormulaContextEntry> fctx,
            String confidence,
            int dataDays,
            int dataDaysNeeded) {
        boolean downsize =
                rule.getResultStatus() != null && DOWNSIZE_STATUSES.contains(rule.getResultStatus());
        // Методология: на уменьшение нужен более строгий контракт по полноте данных.
        // Если уверенность низкая из-за покрытия окна — не даём автоматический даунсайз.
        List<String> blockedBy =
                (downsize && "low".equalsIgnoreCase(confidence))
                        ? List.of(BLOCK_DATA_INCOMPLETE)
                        : List.of();
        String notes =
                (downsize && "low".equalsIgnoreCase(confidence))
                        ? "Недостаточно данных по окну: даунсайз требует более полного покрытия."
                        : null;
        return new ServiceRecommendation(
                rule.getId(),
                rule.getName(),
                rule.getMethodologyCode(),
                rule.getResultStatus(),
                desc,
                preparedFormula,
                fctx,
                confidence,
                dataDays,
                dataDaysNeeded,
                blockedBy,
                notes);
    }

    /**
     * §8.4: при активных gate даунсайз VM помечаем blocked и понижаем уверенность.
     */
    private static List<ServiceRecommendation> applyVmGateBlocking(List<ServiceRecommendation> recs) {
        List<String> gates =
                recs.stream()
                        .map(ServiceRecommendation::methodologyCode)
                        .filter(c -> c != null && VM_GATE_CODES.contains(c))
                        .distinct()
                        .toList();
        if (gates.isEmpty()) {
            return recs;
        }
        List<ServiceRecommendation> out = new ArrayList<>();
        for (ServiceRecommendation r : recs) {
            if (r.methodologyCode() != null && VM_DOWNSIZE_CODES.contains(r.methodologyCode())) {
                String conf = worsenConfidence(r.confidence(), "low");
                List<String> mergedBlocked =
                        java.util.stream.Stream.concat(
                                        (r.blockedBy() == null
                                                ? java.util.stream.Stream.<String>empty()
                                                : r.blockedBy().stream()),
                                        gates.stream())
                                .distinct()
                                .toList();
                String mergedNotes =
                        (r.notes() == null || r.notes().isBlank())
                                ? "Даунсайз при активном gate; см. METHODOLOGY.v2 §8.4."
                                : (r.notes() + " Даунсайз при активном gate; см. METHODOLOGY.v2 §8.4.");
                out.add(
                        new ServiceRecommendation(
                                r.ruleId(),
                                r.ruleName(),
                                r.methodologyCode(),
                                r.resultStatus(),
                                r.description(),
                                r.formula(),
                                r.formulaContext(),
                                conf,
                                r.dataDays(),
                                r.dataDaysNeeded(),
                                mergedBlocked,
                                mergedNotes));
            } else {
                out.add(r);
            }
        }
        return out;
    }

    /** Берём худшую из двух уверенностей (high лучше low). */
    private static String worsenConfidence(String current, String floor) {
        return confidenceRank(current) >= confidenceRank(floor) ? current : floor;
    }

    private static int confidenceRank(String c) {
        if (c == null) {
            return 2;
        }
        return switch (c.toLowerCase()) {
            case "high" -> 0;
            case "medium" -> 1;
            default -> 2;
        };
    }

    private record Coverage(String confidence, int daysPresent, int daysNeeded) {}

    private static String prepareWindowVars(String formula) {
        if (formula == null || formula.isBlank()) return formula;
        Matcher m = WINDOW_FUNC.matcher(formula);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String fn = m.group(1).toUpperCase(); // MAX/MIN/AVG/LAST
            String days = m.group(2);
            String metric = m.group(3).toUpperCase();
            String varKey = metric + "__" + fn + "__W" + days;
            m.appendReplacement(sb, Matcher.quoteReplacement(varKey));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static List<WindowReq> collectWindowReqs(List<RecommendationRule> rules) {
        Map<String, WindowReq> uniq = new HashMap<>();
        for (RecommendationRule r : rules) {
            String f = r.getFormula();
            if (f == null || f.isBlank()) continue;
            Matcher m = WINDOW_FUNC.matcher(f);
            while (m.find()) {
                AnalysisWindowAggregationLoader.Agg agg =
                        switch (m.group(1)) {
                            case "min" -> AnalysisWindowAggregationLoader.Agg.MIN;
                            case "avg" -> AnalysisWindowAggregationLoader.Agg.AVG;
                            case "last" -> AnalysisWindowAggregationLoader.Agg.LAST;
                            default -> AnalysisWindowAggregationLoader.Agg.MAX;
                        };
                int days = Integer.parseInt(m.group(2));
                String metric = m.group(3).toUpperCase();
                String varKey = metric + "__" + agg.name() + "__W" + days;
                String k = metric + "|" + agg.name() + "|" + days;
                uniq.putIfAbsent(k, new WindowReq(metric, days, agg, varKey));
            }
        }
        return uniq.values().stream().toList();
    }

    private static Coverage coverageForFormula(String preparedFormula, Map<String, WindowValue> wctx) {
        if (preparedFormula == null || preparedFormula.isBlank()) {
            return new Coverage("high", 0, 0);
        }
        Pattern p = Pattern.compile("\\b[A-Z0-9_]+__(MAX|MIN|AVG|LAST)__W(1|7|14|30|60|90)\\b");
        Matcher m = p.matcher(preparedFormula);
        double worstRatio = 1.0;
        int worstPresent = 0;
        int worstNeeded = 0;
        boolean any = false;
        while (m.find()) {
            any = true;
            String key = m.group(0);
            int needFallback = Integer.parseInt(m.group(2));
            WindowValue v = (wctx == null) ? null : wctx.get(key);
            if (v == null) {
                worstRatio = 0.0;
                worstPresent = 0;
                worstNeeded = needFallback;
                continue;
            }
            int need = Math.max(v.daysNeeded(), 1);
            int pres = Math.max(v.daysPresent(), 0);
            double ratio = Math.min(1.0, pres / (double) need);
            if (ratio < worstRatio) {
                worstRatio = ratio;
                worstPresent = pres;
                worstNeeded = need;
            }
        }
        // Если формула не использует оконные функции — по покрытию данных сказать нечего.
        if (!any) {
            return new Coverage("high", 0, 0);
        }
        // Если оконные переменные есть, но контекста нет/он пустой — это "нет данных", а не "high".
        if (wctx == null || wctx.isEmpty()) {
            return new Coverage("low", 0, Math.max(worstNeeded, 1));
        }
        String conf = worstRatio >= 0.95 ? "high" : worstRatio >= 0.60 ? "medium" : "low";
        return new Coverage(conf, worstPresent, worstNeeded);
    }

    /**
     * Пороги — это обычные переменные формулы. Мы подмешиваем их в контекст вычисления,
     * чтобы формулы могли ссылаться на {@code THR_*} без жёстко прошитых чисел.
     */
    private Map<String, Double> loadThresholdContext() {
        Map<String, Double> out = new HashMap<>();
        for (var t : ruleThresholdRepository.findAllOrdered()) {
            if (t.getCode() == null || t.getCode().isBlank()) continue;
            if (t.getValue() == null) continue;
            out.put(t.getCode().trim(), t.getValue());
        }
        return out;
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

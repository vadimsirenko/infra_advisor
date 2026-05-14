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
import com.infraadvisor.service.analysis.AnalysisWindowDefaults;
import com.infraadvisor.service.analysis.VmRuleContextEnricher;
import com.infraadvisor.dto.AnalyzeDtos.AnalyzeRequest;
import com.infraadvisor.dto.AnalyzeDtos.FormulaContextEntry;
import com.infraadvisor.dto.AnalyzeDtos.ResourceAnalysisResult;
import com.infraadvisor.dto.AnalyzeDtos.ResourceAnalysisPreviewResult;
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
import com.infraadvisor.service.snapshot.AnalysisSnapshotRepository;
import com.infraadvisor.service.snapshot.ResourceAnalysisSnapshotRepository;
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
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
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
    private final AnalysisSnapshotRepository analysisSnapshotRepository;
    private final ResourceAnalysisSnapshotRepository resourceAnalysisSnapshotRepository;
    private final OkdVmMetricCollectService okdVmMetricCollectService;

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
            TagLinkService tagLinkService,
            AnalysisSnapshotRepository analysisSnapshotRepository,
            ResourceAnalysisSnapshotRepository resourceAnalysisSnapshotRepository,
            OkdVmMetricCollectService okdVmMetricCollectService) {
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
        this.analysisSnapshotRepository = analysisSnapshotRepository;
        this.resourceAnalysisSnapshotRepository = resourceAnalysisSnapshotRepository;
        this.okdVmMetricCollectService = okdVmMetricCollectService;
    }

    private record CollectTargetAnalysis(
            String infra,
            Integer okdId,
            Integer vmId,
            Integer collectTargetId,
            Map<String, Double> ctx,
            List<ServiceRecommendation> recs,
            double loadScore) {}

    /**
     * Данные для снапшота карточки ресурса: то же, что и {@link #analyzeResource(AnalyzeRequest)},
     * но с полным контекстом метрик {@code ctx}, чтобы можно было посчитать сайзинг (As-Is/To-Be/Delta)
     * строго из того же источника, что и список рекомендаций.
     *
     * <p>Публичный record, чтобы его могли использовать сервисы снапшотов без копирования логики.
     * Содержимое рассчитано одним проходом и уже включает фильтрации (противоречия, gate для VM).
     */
    public record SnapshotResourceAnalysis(
            String infraType,
            Integer okdId,
            Integer virtualMachineId,
            /** Таблица {@code container.id}; только для {@code infra_type=okd_container}. */
            Integer containerId,
            Integer collectTargetId,
            Map<String, Double> ctx,
            List<ServiceRecommendation> recommendations,
            double loadScore,
            boolean hasIssues) {}

    /**
     * Результат расчёта рекомендаций для одного сервиса (контейнера).
     *
     * <p>Package-private, чтобы unit-тесты могли проверять выход
     * {@link #evaluateContainerRecommendations(String, Map, Map, Set, List, Map)}.
     */
    record ContainerRecsResult(List<ServiceRecommendation> recs, double loadScore) {}

    private static final Pattern WINDOW_FUNC =
            Pattern.compile("\\b(max|min|avg|last)_w(1|7|14|30|60|90)\\s*\\(\\s*([A-Za-z0-9_]+)\\s*\\)");

    @Transactional(readOnly = true)
    public List<ServiceAnalysisResult> analyze(AnalyzeRequest req) {
        long startedAt = System.nanoTime();
        Instant from = parseAnalyzeInstant(req.fromTs(), "from_ts");
        Instant to = parseAnalyzeInstant(req.toTs(), "to_ts");

        if (req.serviceId() != null) {
            var svcOpt = monitoredServiceRepository.findById(req.serviceId());
            if (svcOpt.isEmpty()) {
                return List.of();
            }
            MonitoredService svcOne = svcOpt.get();
            Integer ctId =
                    req.collectTargetId() != null
                            ? req.collectTargetId()
                            : contextBatchLoader.resolveOkdContainerCollectTargetId(
                                    svcOne.getId(), req.productId(), req.environmentId());
            if (ctId != null) {
                Map<Integer, Application> productsById = loadProductsByIdMap();
                List<ServiceAnalysisResult> out =
                        List.of(
                                analyzeOneOkdContainerWithCollectTarget(
                                        svcOne, req, from, to, ctId, productsById));
                long ms = (System.nanoTime() - startedAt) / 1_000_000;
                log.info(
                        "analyze done in {} ms (single collect_target, serviceId={}, collectTargetId={})",
                        ms,
                        req.serviceId(),
                        ctId);
                return out;
            }
        }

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

        Map<Integer, Application> productsById = loadProductsByIdMap();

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

        RulesWithTags rwt = loadRulesWithTags();
        List<RecommendationRule> rules = rwt.rules();
        Map<Integer, Set<String>> ruleTagsById = rwt.ruleTagsById();
        Map<String, Double> thresholds = loadThresholdContext();
        // Окна правил v2 считаем по "суткам" метрики (metric_date). Чтобы не ловить сдвиги на границе дня,
        // фиксируем трактовку суток как UTC (как и в агрегациях VM/OKD по metric_date).
        LocalDate endDay = to.atZone(ZoneOffset.UTC).toLocalDate();
        // Оконные контексты: собираем по всем правилам (okd_container), но маппим уже на конкретный сервис.
        Map<Integer, Map<String, WindowValue>> windowBySvc =
                windowAggregationLoader.loadForContainers(endDay, serviceIds, collectWindowReqs(rules));
        List<ServiceAnalysisResult> results = new ArrayList<>();

        for (MonitoredService svc : services) {
            Map<String, Double> ctx = new HashMap<>(aggBySvc.getOrDefault(svc.getId(), Map.of()));
            ctx.putAll(thresholds);
            Map<String, WindowValue> wctx = windowBySvc.getOrDefault(svc.getId(), Map.of());
            for (var e : wctx.entrySet()) {
                if (e.getKey() != null && e.getValue() != null && e.getValue().value() != null) {
                    ctx.put(e.getKey(), e.getValue().value());
                }
            }
            String svcInfra =
                    resolveServiceInfra(req.infraType(), inferredInfraByServiceId.get(svc.getId()));
            Set<String> svcTags = new HashSet<>(tagLinkService.containerTags(svc.getId()));

            ContainerRecsResult cr =
                    evaluateContainerRecommendations(svcInfra, ctx, wctx, svcTags, rules, ruleTagsById);

            PecContext pec = pecByServiceId.getOrDefault(svc.getId(), new PecContext(null, null));
            ResourceSizingRow sizingRow =
                    alignSizingRowWithCardPolicy(
                            cr.recs(),
                            eff -> sizingRowForOkdContainer(svc, pec, svcInfra, ctx, eff, productsById));
            results.add(serviceAnalysisResultForContainer(svc, pec, svcInfra, cr, sizingRow));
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

    /**
     * Один контейнер OKD строго по {@code collect_target}: те же метрики, что графики на карточке и что sizing
     * в «Управление ресурсами» при фильтре по продукту/контуру.
     */
    private ServiceAnalysisResult analyzeOneOkdContainerWithCollectTarget(
            MonitoredService svc,
            AnalyzeRequest req,
            Instant from,
            Instant to,
            int collectTargetId,
            Map<Integer, Application> productsById) {
        List<Integer> sid = List.of(svc.getId());
        Map<Integer, String> inferredInfraByServiceId = contextBatchLoader.inferInfraTypeBatch(sid);
        Map<String, Double> ctx =
                new HashMap<>(
                        metricsAggregationLoader.loadAggregatedForCollectTarget(
                                from, to, collectTargetId, InfraTypeCodes.OKD_CONTAINER));
        ctx.putAll(loadThresholdContext());
        LocalDate endDay = to.atZone(ZoneOffset.UTC).toLocalDate();
        RulesWithTags rwt = loadRulesWithTags();
        List<RecommendationRule> rules = rwt.rules();
        Map<Integer, Set<String>> ruleTagsById = rwt.ruleTagsById();
        Map<String, WindowValue> wctx =
                windowAggregationLoader.loadForCollectTarget(
                        endDay, collectTargetId, InfraTypeCodes.OKD_CONTAINER, collectWindowReqs(rules));
        for (var e : wctx.entrySet()) {
            if (e.getKey() != null && e.getValue() != null && e.getValue().value() != null) {
                ctx.put(e.getKey(), e.getValue().value());
            }
        }
        String svcInfra =
                resolveServiceInfra(req.infraType(), inferredInfraByServiceId.get(svc.getId()));
        Set<String> svcTags = new HashSet<>(tagLinkService.containerTags(svc.getId()));
        ContainerRecsResult cr =
                evaluateContainerRecommendations(svcInfra, ctx, wctx, svcTags, rules, ruleTagsById);
        PecContext pec =
                req.productId() != null && req.environmentId() != null
                        ? new PecContext(req.productId(), req.environmentId())
                        : contextBatchLoader
                                .loadPecContextBatch(sid)
                                .getOrDefault(svc.getId(), new PecContext(null, null));
        ResourceSizingRow sizingRow =
                alignSizingRowWithCardPolicy(
                        cr.recs(),
                        eff -> sizingRowForOkdContainer(svc, pec, svcInfra, ctx, eff, productsById));
        return serviceAnalysisResultForContainer(svc, pec, svcInfra, cr, sizingRow);
    }

    /** Ответ /analyze для контейнера: рекомендации только если сайзинг предлагает ненулевые дельты. */
    private ServiceAnalysisResult serviceAnalysisResultForContainer(
            MonitoredService svc,
            PecContext pec,
            String svcInfra,
            ContainerRecsResult cr,
            ResourceSizingRow sizingRow) {
        List<ServiceRecommendation> effRecs =
                ResourceCardRecommendationPolicy.effectiveRecommendations(sizingRow, cr.recs());
        double rawLs = Math.round(cr.loadScore() * 1000.0) / 1000.0;
        double effLs = ResourceCardRecommendationPolicy.effectiveLoadScore(sizingRow, cr.recs(), rawLs);
        boolean effHi = ResourceCardRecommendationPolicy.effectiveHasIssues(sizingRow, cr.recs());
        return new ServiceAnalysisResult(
                svc.getId(),
                svc.getCode(),
                svc.getName(),
                svcInfra != null ? svcInfra : "unknown",
                pec.productId(),
                pec.environmentId(),
                effRecs,
                effLs,
                effHi,
                sizingRow);
    }

    private Map<Integer, Application> loadProductsByIdMap() {
        return productRepository.findAll().stream()
                .collect(Collectors.toMap(Application::getId, p -> p, (a, b) -> a));
    }

    /**
     * Та же формула As-Is/To-Be, что и строка «Управление ресурсами» для контейнера, но из уже посчитанного
     * контекста анализа (левый столбец карточки).
     */
    private ResourceSizingRow sizingRowForOkdContainer(
            MonitoredService svc,
            PecContext pec,
            String svcInfra,
            Map<String, Double> ctx,
            List<ServiceRecommendation> recs,
            Map<Integer, Application> productsById) {
        Application app = pec.productId() != null ? productsById.get(pec.productId()) : null;
        String pcode =
                app != null
                        ? app.getCode()
                        : (pec.productId() != null ? String.valueOf(pec.productId()) : "—");
        String pname = app != null ? app.getName() : "—";
        return ResourceSizingCalculator.okdContainer(
                ctx,
                recs,
                pcode,
                pname,
                pec.environmentId(),
                containerResourceTypeLabel(svcInfra),
                svc.getName() != null && !svc.getName().isBlank() ? svc.getName() : svc.getCode(),
                svc.getId());
    }

    @Transactional(readOnly = true)
    public ResourceAnalysisResult analyzeResource(AnalyzeRequest req) {
        long startedAt = System.nanoTime();
        CollectTargetAnalysis b = analyzeCollectTarget(req);
        SnapshotResourceAnalysis snap =
                new SnapshotResourceAnalysis(
                        b.infra(),
                        b.okdId(),
                        b.vmId(),
                        null,
                        b.collectTargetId(),
                        b.ctx(),
                        b.recs(),
                        Math.round(b.loadScore() * 1000.0) / 1000.0,
                        !b.recs().isEmpty());
        ResourceSizingRow sizing = buildSizingRowFromSnapshot(snap);
        List<ServiceRecommendation> effRecs =
                ResourceCardRecommendationPolicy.effectiveRecommendations(sizing, b.recs());
        double rawLs = Math.round(b.loadScore() * 1000.0) / 1000.0;
        double effLs = ResourceCardRecommendationPolicy.effectiveLoadScore(sizing, b.recs(), rawLs);
        boolean effHi = ResourceCardRecommendationPolicy.effectiveHasIssues(sizing, b.recs());
        long ms = (System.nanoTime() - startedAt) / 1_000_000;
        log.info(
                "analyze-resource done in {} ms (infraType={}, okdId={}, vmId={}, collectTargetId={}, recs={})",
                ms,
                b.infra(),
                b.okdId(),
                b.vmId(),
                b.collectTargetId(),
                effRecs.size());
        return new ResourceAnalysisResult(
                b.infra(),
                b.okdId(),
                b.vmId(),
                b.collectTargetId(),
                effRecs,
                effLs,
                effHi);
    }

    /**
     * То же самое, что {@link #analyzeResource(AnalyzeRequest)}, но возвращает дополнительно {@code ctx}.
     *
     * <p>Используется для сохранения снапшота карточки ресурса: и левая, и правая панель должны
     * строиться из одного и того же рассчитанного контекста.
     */
    @Transactional(readOnly = true)
    public SnapshotResourceAnalysis analyzeResourceForSnapshot(AnalyzeRequest req) {
        CollectTargetAnalysis b = analyzeCollectTarget(req);
        return new SnapshotResourceAnalysis(
                b.infra(),
                b.okdId(),
                b.vmId(),
                null,
                b.collectTargetId(),
                b.ctx(),
                b.recs(),
                Math.round(b.loadScore() * 1000.0) / 1000.0,
                !b.recs().isEmpty());
    }

    /**
     * Снапшот анализа для сервиса-контейнера OKD (один {@code collect_target} по продукту/контуру).
     */
    @Transactional(readOnly = true)
    public SnapshotResourceAnalysis analyzeOkdContainerForSnapshot(
            int containerId,
            Integer productId,
            Integer environmentId,
            OffsetDateTime fromOdt,
            OffsetDateTime toOdt) {
        MonitoredService svc =
                monitoredServiceRepository
                        .findById(containerId)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "container не найден: id=" + containerId));
        Instant from = fromOdt.toInstant();
        Instant to = toOdt.toInstant();
        Integer ctId =
                contextBatchLoader.resolveOkdContainerCollectTargetId(
                        containerId, productId, environmentId);
        if (ctId == null) {
            throw new IllegalStateException(
                    "Не найден collect_target для container_id="
                            + containerId
                            + " в выбранном продукте/контуре");
        }
        List<Integer> sid = List.of(svc.getId());
        Map<Integer, String> inferredInfraByServiceId = contextBatchLoader.inferInfraTypeBatch(sid);
        Map<String, Double> ctx =
                new HashMap<>(
                        metricsAggregationLoader.loadAggregatedForCollectTarget(
                                from, to, ctId, InfraTypeCodes.OKD_CONTAINER));
        ctx.putAll(loadThresholdContext());
        LocalDate endDay = toOdt.toLocalDate();
        RulesWithTags rwt = loadRulesWithTags();
        List<RecommendationRule> rules = rwt.rules();
        Map<Integer, Set<String>> ruleTagsById = rwt.ruleTagsById();
        Map<String, WindowValue> wctx =
                windowAggregationLoader.loadForCollectTarget(
                        endDay, ctId, InfraTypeCodes.OKD_CONTAINER, collectWindowReqs(rules));
        for (var e : wctx.entrySet()) {
            if (e.getKey() != null && e.getValue() != null && e.getValue().value() != null) {
                ctx.put(e.getKey(), e.getValue().value());
            }
        }
        String svcInfra = resolveServiceInfra(null, inferredInfraByServiceId.get(svc.getId()));
        Set<String> svcTags = new HashSet<>(tagLinkService.containerTags(svc.getId()));
        ContainerRecsResult cr =
                evaluateContainerRecommendations(svcInfra, ctx, wctx, svcTags, rules, ruleTagsById);
        double ls = Math.round(cr.loadScore() * 1000.0) / 1000.0;
        return new SnapshotResourceAnalysis(
                InfraTypeCodes.OKD_CONTAINER,
                null,
                null,
                containerId,
                ctId,
                ctx,
                cr.recs(),
                ls,
                !cr.recs().isEmpty());
    }

    /**
     * «Живой» пересчёт VM/OKD для карточки без записи в снапшот (другой период по кнопке «Обновить»).
     *
     * <p>Тот же движок, что и при построении снапшота, плюс строка sizing в одном ответе.
     *
     * <p>Для {@code infra_type=okd_container} передайте {@code serviceId}, {@code productId}, {@code environmentId}
     * — используется тот же расчёт, что и при сохранении единого снэпшота.
     */
    @Transactional(readOnly = true)
    public ResourceAnalysisPreviewResult previewResourceAnalysis(AnalyzeRequest req) {
        String previewInfra = req.infraType() == null ? "" : req.infraType().trim().toLowerCase(Locale.ROOT);
        SnapshotResourceAnalysis a;
        if (InfraTypeCodes.OKD_CONTAINER.equals(previewInfra)
                && req.serviceId() != null
                && req.productId() != null
                && req.environmentId() != null) {
            Instant from = parseAnalyzeInstant(req.fromTs(), "from_ts");
            Instant to = parseAnalyzeInstant(req.toTs(), "to_ts");
            a =
                    analyzeOkdContainerForSnapshot(
                            req.serviceId(),
                            req.productId(),
                            req.environmentId(),
                            from.atZone(ZoneOffset.UTC).toOffsetDateTime(),
                            to.atZone(ZoneOffset.UTC).toOffsetDateTime());
        } else {
            a = analyzeResourceForSnapshot(req);
        }
        ResourceSizingRow sizing = buildSizingRowFromSnapshot(a);
        double rawLs = Math.round(a.loadScore() * 1000.0) / 1000.0;
        List<ServiceRecommendation> effRecs =
                ResourceCardRecommendationPolicy.effectiveRecommendations(sizing, a.recommendations());
        double effLs = ResourceCardRecommendationPolicy.effectiveLoadScore(sizing, a.recommendations(), rawLs);
        boolean effHi = ResourceCardRecommendationPolicy.effectiveHasIssues(sizing, a.recommendations());
        return new ResourceAnalysisPreviewResult(
                a.infraType(),
                a.okdId(),
                a.virtualMachineId(),
                a.collectTargetId(),
                effRecs,
                effLs,
                effHi,
                sizing);
    }

    /**
     * Collect target сервиса OKD в выбранном продукте и контуре (для постановки расчёта снэпшота в очередь).
     */
    @Transactional(readOnly = true)
    public Integer resolveOkdContainerCollectTargetId(int serviceId, int productId, int environmentId) {
        return contextBatchLoader.resolveOkdContainerCollectTargetId(serviceId, productId, environmentId);
    }

    /**
     * Строка As-Is/To-Be из уже посчитанного {@link SnapshotResourceAnalysis} — в том же виде, что уходит
     * в {@code resource_analysis_snapshot.sizing_row} (единая формула с воркером снапшотов).
     *
     * <p>Сайзинг строим по тем же правилам, что попадают на карточку после
     * {@link ResourceCardRecommendationPolicy}: иначе справа остаётся «чужая» Δ по оси (например −22 GiB RAM
     * от правила RAM «вверх»), а пояснение и список слева уже без этой рекомендации.
     */
    public ResourceSizingRow buildSizingRowFromSnapshot(SnapshotResourceAnalysis a) {
        return buildSizingAlignmentFromSnapshot(a).sizingRow();
    }

    /**
     * Строка сайзинга и тот поднабор рекомендаций, который реально участвовал в последнем проходе
     * выравнивания с {@link ResourceCardRecommendationPolicy} (для победителей по осям в БД).
     */
    public SnapshotSizingAlignment buildSizingAlignmentFromSnapshot(SnapshotResourceAnalysis a) {
        return alignSizingRowWithCardPolicyWithEff(
                a.recommendations(), recs -> buildSizingRowFromSnapshotWithRecs(a, recs));
    }

    /** Результат выравнивания сайзинга с политикой карточки. */
    public record SnapshotSizingAlignment(
            ResourceSizingRow sizingRow, List<ServiceRecommendation> effectiveRecommendationsForSizing) {
        public SnapshotSizingAlignment {
            effectiveRecommendationsForSizing =
                    effectiveRecommendationsForSizing == null
                            ? List.of()
                            : List.copyOf(effectiveRecommendationsForSizing);
        }
    }

    /**
     * Один проход калькулятора по подмножеству рекомендаций (для согласования с политикой карточки).
     */
    private ResourceSizingRow buildSizingRowFromSnapshotWithRecs(
            SnapshotResourceAnalysis a, List<ServiceRecommendation> recs) {
        List<ServiceRecommendation> r = recs == null ? List.of() : recs;
        String infra = a.infraType();
        Integer vmId = a.virtualMachineId();
        Integer okdId = a.okdId();
        String productCode = "";
        String productName = "—";
        Integer environmentId = null;
        String resourceName = "—";
        Integer productId = null;
        if (InfraTypeCodes.VM.equals(infra) && vmId != null) {
            var v = virtualMachineEntityRepository.listForFilters(null, null).stream()
                    .filter(x -> vmId.equals(x.getId()))
                    .findFirst()
                    .orElse(null);
            if (v != null) {
                environmentId = v.getEnvironmentId();
                productId = v.getProductId();
                resourceName =
                        (v.getHostName() != null && !v.getHostName().isBlank())
                                ? v.getHostName()
                                : (v.getIp() != null ? v.getIp() : "VM");
                Application app = productId != null ? productRepository.findById(productId).orElse(null) : null;
                productCode = app != null ? app.getCode() : String.valueOf(productId);
                productName = app != null ? app.getName() : "—";
            }
        } else if (InfraTypeCodes.OKD.equals(infra) && okdId != null) {
            var o = okdEntityRepository.listForFilters(null, null).stream()
                    .filter(x -> okdId.equals(x.getId()))
                    .findFirst()
                    .orElse(null);
            if (o != null) {
                environmentId = o.getEnvironmentId();
                productId = o.getProductId();
                resourceName = o.getNamespace() != null ? o.getNamespace() : "—";
                Application app = productId != null ? productRepository.findById(productId).orElse(null) : null;
                productCode = app != null ? app.getCode() : String.valueOf(productId);
                productName = app != null ? app.getName() : "—";
            }
        } else if (InfraTypeCodes.OKD_CONTAINER.equals(infra) && a.containerId() != null) {
            var svc = monitoredServiceRepository.findById(a.containerId()).orElse(null);
            if (svc != null) {
                PecContext pec =
                        contextBatchLoader
                                .loadPecContextBatch(List.of(svc.getId()))
                                .getOrDefault(svc.getId(), new PecContext(null, null));
                environmentId = pec.environmentId();
                productId = pec.productId() != null ? pec.productId() : svc.getProductId();
                resourceName =
                        svc.getName() != null && !svc.getName().isBlank()
                                ? svc.getName()
                                : (svc.getCode() != null ? svc.getCode() : "—");
                Application app = productId != null ? productRepository.findById(productId).orElse(null) : null;
                productCode = app != null ? app.getCode() : String.valueOf(productId);
                productName = app != null ? app.getName() : "—";
            }
            String inferred =
                    contextBatchLoader
                            .inferInfraTypeBatch(List.of(a.containerId()))
                            .getOrDefault(a.containerId(), InfraTypeCodes.OKD_CONTAINER);
            String svcInfra = inferred != null ? inferred : InfraTypeCodes.OKD_CONTAINER;
            return ResourceSizingCalculator.okdContainer(
                    a.ctx(),
                    r,
                    productCode,
                    productName,
                    environmentId,
                    containerResourceTypeLabel(svcInfra),
                    resourceName,
                    a.containerId());
        }
        if (InfraTypeCodes.VM.equals(infra) && vmId != null) {
            return ResourceSizingCalculator.virtualMachine(
                    a.ctx(), r, productCode, productName, environmentId, resourceName, vmId);
        }
        return ResourceSizingCalculator.okdNamespace(
                a.ctx(), r, productCode, productName, environmentId, resourceName, okdId == null ? -1 : okdId);
    }

    /**
     * Фикс-пойнт: дельты строки сайзинга не ссылаются на правила, которые политика карточки отбрасывает.
     */
    private ResourceSizingRow alignSizingRowWithCardPolicy(
            List<ServiceRecommendation> rawRecs,
            Function<List<ServiceRecommendation>, ResourceSizingRow> buildFromRecs) {
        return alignSizingRowWithCardPolicyWithEff(rawRecs, buildFromRecs).sizingRow();
    }

    private SnapshotSizingAlignment alignSizingRowWithCardPolicyWithEff(
            List<ServiceRecommendation> rawRecs,
            Function<List<ServiceRecommendation>, ResourceSizingRow> buildFromRecs) {
        List<ServiceRecommendation> raw = rawRecs == null ? List.of() : List.copyOf(rawRecs);
        ResourceSizingRow sizing = buildFromRecs.apply(raw);
        List<ServiceRecommendation> lastEff = List.of();
        for (int i = 0; i < 4; i++) {
            List<ServiceRecommendation> eff =
                    ResourceCardRecommendationPolicy.effectiveRecommendations(sizing, raw, false);
            ResourceSizingRow next = buildFromRecs.apply(eff);
            lastEff = eff;
            if (next.equals(sizing)) {
                return new SnapshotSizingAlignment(sizing, eff);
            }
            sizing = next;
        }
        return new SnapshotSizingAlignment(sizing, lastEff);
    }

    /**
     * Таблица As-Is / To-Be. {@code product_id} / {@code environment_id} необязательны (null = все продукты /
     * все контуры в рамках выбранного продукта). Список типов инфры null = все типы.
     *
     * <p>При {@code use_latest_analysis_snapshots=true} даты в запросе не нужны: VM/OKD читаются по последнему
     * успешному снапшоту; контейнеры считаются за окно по умолчанию на сервере.
     */
    @Transactional
    public List<ResourceSizingRow> resourceManagement(ResourceManagementRequest req) {
        boolean useLatest = Boolean.TRUE.equals(req.useLatestAnalysisSnapshots());
        Instant from;
        Instant to;
        if (useLatest) {
            from = AnalysisWindowDefaults.analyzeFromInclusiveUtc();
            to = AnalysisWindowDefaults.analyzeToInclusiveUtc();
        } else {
            if (req.fromTs() == null
                    || req.fromTs().isBlank()
                    || req.toTs() == null
                    || req.toTs().isBlank()) {
                throw new IllegalArgumentException(
                        "Укажите from_ts и to_ts или включите use_latest_analysis_snapshots");
            }
            from = parseAnalyzeInstant(req.fromTs(), "from_ts");
            to = parseAnalyzeInstant(req.toTs(), "to_ts");
        }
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
        List<MonitoredService> rmLinkedServices = List.of();
        if (!selectedService.isEmpty()) {
            String cat =
                    selectedService.size() == 1
                            ? selectedService.get(0)
                            : null;
            if (InfraTypeCodes.OKD.equals(cat)) {
                cat = InfraTypeCodes.OKD_CONTAINER;
            }
            List<MonitoredService> services = monitoredServiceRepository.findLinkedViaOkdPec(pid, eid, cat);
            rmLinkedServices = services;
            if (!services.isEmpty()) {
                List<Integer> serviceIds = services.stream().map(MonitoredService::getId).toList();
                Map<Integer, PecContext> pecByServiceId = contextBatchLoader.loadPecContextBatch(serviceIds);
                Map<Integer, String> inferredInfraByServiceId = contextBatchLoader.inferInfraTypeBatch(serviceIds);
                OffsetDateTime fromOdt = from.atOffset(ZoneOffset.UTC);
                OffsetDateTime toOdt = to.atOffset(ZoneOffset.UTC);
                List<String> lowered =
                        selectedService.stream().map(s -> s.toLowerCase(Locale.ROOT)).toList();
                List<AnalysisSnapshotRepository.SnapshotSizingRow> snapRows =
                        resourceAnalysisSnapshotRepository.loadSizingRowsForResourceManagementContainers(
                                pid, eid, fromOdt, toOdt, useLatest, onlyWithRecommendations, lowered);
                for (AnalysisSnapshotRepository.SnapshotSizingRow s : snapRows) {
                    acc.add(new ScoredSizingRow(s.row(), s.loadScore(), s.hasRecs()));
                }
                Set<Integer> presentContainerIds =
                        snapRows.stream()
                                .map(sr -> sr.row().resourceCardId())
                                .filter(Objects::nonNull)
                                .collect(Collectors.toSet());
                OffsetDateTime enqueueFrom =
                        useLatest
                                ? AnalysisWindowDefaults.snapshotFromInclusiveUtc()
                                : fromOdt;
                OffsetDateTime enqueueTo =
                        useLatest ? AnalysisWindowDefaults.snapshotToInclusiveUtc() : toOdt;
                for (MonitoredService svc : services) {
                    PecContext pec =
                            pid != null && eid != null
                                    ? new PecContext(pid, eid)
                                    : pecByServiceId.getOrDefault(svc.getId(), new PecContext(null, null));
                    String svcInfra =
                            resolveServiceInfra(null, inferredInfraByServiceId.get(svc.getId()));
                    if (svcInfra == null || !effectiveInfra.contains(svcInfra.toLowerCase(Locale.ROOT))) {
                        continue;
                    }
                    if (presentContainerIds.contains(svc.getId())) {
                        continue;
                    }
                    Integer ctId =
                            pec.productId() != null && pec.environmentId() != null
                                    ? contextBatchLoader.resolveOkdContainerCollectTargetId(
                                            svc.getId(), pec.productId(), pec.environmentId())
                                    : null;
                    if (ctId == null) {
                        continue;
                    }
                    if (InfraTypeCodes.OKD_CONTAINER.equalsIgnoreCase(svcInfra)) {
                        analysisSnapshotRepository.enqueueRunForceOkdContainer(
                                svc.getId(),
                                ctId,
                                enqueueFrom,
                                enqueueTo,
                                pec.productId(),
                                pec.environmentId(),
                                "");
                    }
                }
            }
        }

        if (effectiveInfra.contains(InfraTypeCodes.OKD)) {
            List<AnalysisSnapshotRepository.SnapshotSizingRow> okdRows =
                    useLatest
                            ? resourceAnalysisSnapshotRepository.loadSizingRowsForResourceManagementOkd(
                                    pid, eid, null, null, true, onlyWithRecommendations)
                            : resourceAnalysisSnapshotRepository.loadSizingRowsForResourceManagementOkd(
                                    pid,
                                    eid,
                                    from.atOffset(ZoneOffset.UTC),
                                    to.atOffset(ZoneOffset.UTC),
                                    false,
                                    onlyWithRecommendations);
            for (AnalysisSnapshotRepository.SnapshotSizingRow s : okdRows) {
                acc.add(new ScoredSizingRow(s.row(), s.loadScore(), s.hasRecs()));
            }
            OffsetDateTime enqueueFrom =
                    useLatest
                            ? AnalysisWindowDefaults.snapshotFromInclusiveUtc()
                            : from.atOffset(ZoneOffset.UTC);
            OffsetDateTime enqueueTo =
                    useLatest
                            ? AnalysisWindowDefaults.snapshotToInclusiveUtc()
                            : to.atOffset(ZoneOffset.UTC);
            for (OkdEntityRepository.OkdListRow o : okdEntityRepository.listForFilters(pid, eid)) {
                if (useLatest
                        && analysisSnapshotRepository.findLatestReadyRunId(
                                        InfraTypeCodes.OKD, null, o.getId())
                                != null) {
                    continue;
                }
                Integer ctId = okdVmMetricCollectService.resolveOrInsertOkdCollectTarget(o.getId());
                if (ctId == null) {
                    continue;
                }
                analysisSnapshotRepository.enqueueRunIfAbsent(
                        InfraTypeCodes.OKD,
                        null,
                        o.getId(),
                        enqueueFrom,
                        enqueueTo,
                        o.getProductId(),
                        o.getEnvironmentId(),
                        ctId,
                        "");
            }
        }

        if (effectiveInfra.contains(InfraTypeCodes.VM)) {
            List<AnalysisSnapshotRepository.SnapshotSizingRow> vmRows =
                    useLatest
                            ? resourceAnalysisSnapshotRepository.loadSizingRowsForResourceManagementVm(
                                    pid, eid, null, null, true, onlyWithRecommendations)
                            : resourceAnalysisSnapshotRepository.loadSizingRowsForResourceManagementVm(
                                    pid,
                                    eid,
                                    from.atOffset(ZoneOffset.UTC),
                                    to.atOffset(ZoneOffset.UTC),
                                    false,
                                    onlyWithRecommendations);
            for (AnalysisSnapshotRepository.SnapshotSizingRow s : vmRows) {
                acc.add(new ScoredSizingRow(s.row(), s.loadScore(), s.hasRecs()));
            }
            OffsetDateTime enqueueFrom =
                    useLatest
                            ? AnalysisWindowDefaults.snapshotFromInclusiveUtc()
                            : from.atOffset(ZoneOffset.UTC);
            OffsetDateTime enqueueTo =
                    useLatest
                            ? AnalysisWindowDefaults.snapshotToInclusiveUtc()
                            : to.atOffset(ZoneOffset.UTC);
            for (VirtualMachineEntityRepository.VmListRow v : virtualMachineEntityRepository.listForFilters(pid, eid)) {
                if (useLatest
                        && analysisSnapshotRepository.findLatestReadyRunId(InfraTypeCodes.VM, v.getId(), null)
                                != null) {
                    continue;
                }
                Integer ctId = okdVmMetricCollectService.resolveOrInsertVmCollectTarget(v.getId());
                if (ctId == null) {
                    continue;
                }
                analysisSnapshotRepository.enqueueRunIfAbsent(
                        InfraTypeCodes.VM,
                        v.getId(),
                        null,
                        enqueueFrom,
                        enqueueTo,
                        v.getProductId(),
                        v.getEnvironmentId(),
                        ctId,
                        "");
            }
        }

        if (!onlyWithRecommendations) {
            enrichResourceManagementWithMissingRows(
                    acc, effectiveInfra, pid, eid, products, selectedService, rmLinkedServices);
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

    /**
     * Режим «все объекты»: добавляем VM/OKD/контейнеры из справочников по фильтрам, для которых ещё нет строки
     * снапшота (нули в сайзинге — снапшот можно дождаться отдельно).
     */
    private void enrichResourceManagementWithMissingRows(
            List<ScoredSizingRow> acc,
            Set<String> effectiveInfra,
            Integer pid,
            Integer eid,
            Map<Integer, Application> products,
            List<String> selectedService,
            List<MonitoredService> rmLinkedServices) {
        Set<String> seen = resourceManagementRowKeys(acc);
        if (effectiveInfra.contains(InfraTypeCodes.VM)) {
            for (VirtualMachineEntityRepository.VmListRow v : virtualMachineEntityRepository.listForFilters(pid, eid)) {
                String key = "vm:" + v.getId();
                if (seen.contains(key)) {
                    continue;
                }
                Application app = products.get(v.getProductId());
                String pc = app != null ? app.getCode() : String.valueOf(v.getProductId());
                String pn = app != null ? app.getName() : "—";
                ResourceSizingRow row =
                        ResourceSizingCalculator.virtualMachine(
                                Map.of(),
                                List.of(),
                                pc,
                                pn,
                                v.getEnvironmentId(),
                                vmListRowTitle(v),
                                v.getId());
                acc.add(new ScoredSizingRow(row, 0.0, false));
                seen.add(key);
            }
        }
        if (effectiveInfra.contains(InfraTypeCodes.OKD)) {
            for (OkdEntityRepository.OkdListRow o : okdEntityRepository.listForFilters(pid, eid)) {
                String key = "okd:" + o.getId();
                if (seen.contains(key)) {
                    continue;
                }
                Application app = products.get(o.getProductId());
                String pc = app != null ? app.getCode() : String.valueOf(o.getProductId());
                String pn = app != null ? app.getName() : "—";
                String ns = o.getNamespace() != null ? o.getNamespace() : "—";
                ResourceSizingRow row =
                        ResourceSizingCalculator.okdNamespace(
                                Map.of(), List.of(), pc, pn, o.getEnvironmentId(), ns, o.getId());
                acc.add(new ScoredSizingRow(row, 0.0, false));
                seen.add(key);
            }
        }
        if (!selectedService.isEmpty() && rmLinkedServices != null && !rmLinkedServices.isEmpty()) {
            Set<String> loweredSelected =
                    selectedService.stream().map(s -> s.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
            List<Integer> serviceIds = rmLinkedServices.stream().map(MonitoredService::getId).toList();
            Map<Integer, PecContext> pecByServiceId = contextBatchLoader.loadPecContextBatch(serviceIds);
            Map<Integer, String> inferredInfraByServiceId = contextBatchLoader.inferInfraTypeBatch(serviceIds);
            for (MonitoredService svc : rmLinkedServices) {
                PecContext pec =
                        pid != null && eid != null
                                ? new PecContext(pid, eid)
                                : pecByServiceId.getOrDefault(svc.getId(), new PecContext(null, null));
                String svcInfra = resolveServiceInfra(null, inferredInfraByServiceId.get(svc.getId()));
                if (svcInfra == null || !effectiveInfra.contains(svcInfra.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                if (!loweredSelected.contains(svcInfra.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                String key = "container:" + svc.getId();
                if (seen.contains(key)) {
                    continue;
                }
                Integer ctId =
                        pec.productId() != null && pec.environmentId() != null
                                ? contextBatchLoader.resolveOkdContainerCollectTargetId(
                                        svc.getId(), pec.productId(), pec.environmentId())
                                : null;
                if (ctId == null) {
                    continue;
                }
                Integer prodId = pec.productId() != null ? pec.productId() : svc.getProductId();
                Application app = prodId != null ? products.get(prodId) : null;
                String pc = app != null ? app.getCode() : (prodId != null ? String.valueOf(prodId) : "?");
                String pn = app != null ? app.getName() : "—";
                Integer envId = pec.environmentId();
                String resourceName =
                        svc.getName() != null && !svc.getName().isBlank()
                                ? svc.getName()
                                : (svc.getCode() != null ? svc.getCode() : "—");
                ResourceSizingRow row =
                        ResourceSizingCalculator.okdContainer(
                                Map.of(),
                                List.of(),
                                pc,
                                pn,
                                envId,
                                containerResourceTypeLabel(
                                        svcInfra != null ? svcInfra : InfraTypeCodes.OKD_CONTAINER),
                                resourceName,
                                svc.getId());
                acc.add(new ScoredSizingRow(row, 0.0, false));
                seen.add(key);
            }
        }
    }

    private static Set<String> resourceManagementRowKeys(List<ScoredSizingRow> acc) {
        Set<String> out = new HashSet<>();
        for (ScoredSizingRow x : acc) {
            ResourceSizingRow r = x.row();
            if (r == null) {
                continue;
            }
            String t = r.resourceCardType();
            Integer id = r.resourceCardId();
            if (t == null || id == null) {
                continue;
            }
            out.add(t.toLowerCase(Locale.ROOT) + ":" + id);
        }
        return out;
    }

    private static String vmListRowTitle(VirtualMachineEntityRepository.VmListRow v) {
        String hn = v.getHostName() != null ? v.getHostName().trim() : "";
        if (!hn.isEmpty()) {
            return hn;
        }
        String ip = v.getIp() != null ? v.getIp().trim() : "";
        return ip.isEmpty() ? "VM" : ip;
    }

    private record ScoredSizingRow(ResourceSizingRow row, double loadScore, boolean hasRecommendations) {}

    /**
     * Если по одному измерению (CPU/RAM/Disk) одновременно сработали рекомендации и на увеличение, и на уменьшение,
     * для сайзинга и правого блока карточки оставляем только "увеличить".
     *
     * <p>Так проще и понятнее пользователю: сначала устраняем симптомы нехватки ресурса, а даунсайз — только когда
     * нет симптомов. Иначе получаются противоречивые "слева add, справа reduce".
     */
    private static List<ServiceRecommendation> dropContradictingSizingRecs(List<ServiceRecommendation> recs) {
        if (recs == null || recs.isEmpty()) {
            return recs == null ? List.of() : recs;
        }
        Map<String, Boolean> hasAddByDim = new HashMap<>();
        for (ServiceRecommendation r : recs) {
            String dim = ResourceSizingCalculatorDim.dimension(r.methodologyCode());
            if (dim == null) {
                continue;
            }
            String st = r.resultStatus() != null ? r.resultStatus() : "";
            if (isUpsizeStatus(st, dim)) {
                hasAddByDim.put(dim, true);
            }
        }
        if (hasAddByDim.isEmpty()) {
            return recs;
        }
        List<ServiceRecommendation> out = new ArrayList<>();
        for (ServiceRecommendation r : recs) {
            String dim = ResourceSizingCalculatorDim.dimension(r.methodologyCode());
            if (dim != null && Boolean.TRUE.equals(hasAddByDim.get(dim))) {
                String st = r.resultStatus() != null ? r.resultStatus() : "";
                if (isDownsizeStatus(st, dim)) {
                    continue;
                }
            }
            out.add(r);
        }
        return out;
    }

    private static boolean isUpsizeStatus(String status, String dim) {
        String s = status == null ? "" : status;
        return switch (dim) {
            case "cpu" -> "add_cpu".equals(s);
            case "ram" -> "add_ram".equals(s);
            case "disk" -> "expand_disk".equals(s);
            default -> false;
        };
    }

    private static boolean isDownsizeStatus(String status, String dim) {
        String s = status == null ? "" : status;
        return switch (dim) {
            case "cpu" -> "reduce_cpu".equals(s);
            case "ram" -> "reduce_ram".equals(s);
            case "disk" -> "plan_disk_shrink".equals(s);
            default -> false;
        };
    }

    /**
     * Мини-копия dimension() из ResourceSizingCalculator (приватный метод), чтобы не раздувать его API.
     * Тут нам нужно только сопоставление кода методологии → измерение.
     */
    private static final class ResourceSizingCalculatorDim {
        static String dimension(String methodologyCode) {
            if (methodologyCode == null || methodologyCode.isBlank()) {
                return null;
            }
            return switch (methodologyCode) {
                case "R-SVC-CPU-UP-01",
                        "R-SVC-CPU-UP-02",
                        "R-SVC-CPU-DOWN-01",
                        "R-VM-CPU-UP-01",
                        "R-VM-CPU-UP-02",
                        "R-VM-CPU-DOWN-01",
                        "R-NS-CPU-UP-01",
                        "R-NS-CPU-DOWN-01" -> "cpu";
                case "R-SVC-RAM-UP-01",
                        "R-SVC-RAM-UP-02",
                        "R-SVC-RAM-DOWN-01",
                        "R-VM-RAM-UP-01",
                        "R-VM-RAM-UP-02",
                        "R-VM-RAM-DOWN-01",
                        "R-NS-RAM-UP-01",
                        "R-NS-RAM-DOWN-01" -> "ram";
                case "R-SVC-EPH-UP-01",
                        "R-SVC-EPH-DOWN-01",
                        "R-VM-DISK-UP-01",
                        "R-VM-DISK-DOWN-01",
                        "R-NS-STOR-UP-01",
                        "R-NS-STOR-DOWN-01" -> "disk";
                default -> null;
            };
        }
    }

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

    /** Нормализация фильтра типов инфры (дашборд и др. экраны). */
    public static Set<String> normalizedInfraFilter(List<String> infraTypes) {
        return normalizeInfraFilter(infraTypes);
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
            if (InfraTypeCodes.VM.equals(infra)
                    && ("R-VM-RAM-UP-01".equals(rule.getMethodologyCode())
                            || "R-VM-RAM-UP-02".equals(rule.getMethodologyCode()))) {
                List<String> extras = new ArrayList<>(List.of("VM_MEM_USED__MAX__W30", "VM_MEM_TOTAL__MAX__W30"));
                if ("R-VM-RAM-UP-02".equals(rule.getMethodologyCode())) {
                    extras.add("K_vm_ram_swap_up_min_ratio");
                }
                for (String extra : extras) {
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
        recs = dropContradictingSizingRecs(recs);
        recs.sort(Comparator.comparingInt(ServiceRecommendation::ruleId));
        if (InfraTypeCodes.VM.equals(infra)) {
            recs = applyVmGateBlocking(recs);
        }
        return new CollectTargetAnalysis(infra, okdId, vmId, ctId, ctx, recs, loadScore);
    }

    /**
     * Единый «движок» расчёта рекомендаций для одного сервиса (контейнера). Используется одинаково и в
     * {@link #analyze(AnalyzeRequest)} (левый блок карточки в UI), и в
     * {@link #resourceManagement(ResourceManagementRequest)} (правый Sizing-блок). Так список рекомендаций
     * не «уезжает» между двумя ответами API: правила, теги, окна, фильтры — везде одни и те же.
     *
     * <p>Метод возвращает уже отфильтрованный (через {@link #dropContradictingSizingRecs(List)}) и
     * отсортированный по {@code ruleId} список рекомендаций плюс сводный {@code load_score}.
     *
     * <p>{@code static} и package-private, чтобы напрямую покрывать unit-тестами (без Spring-контекста).
     */
    static ContainerRecsResult evaluateContainerRecommendations(
            String svcInfra,
            Map<String, Double> ctx,
            Map<String, WindowValue> wctx,
            Set<String> svcTags,
            List<RecommendationRule> rules,
            Map<Integer, Set<String>> ruleTagsById) {
        List<ServiceRecommendation> recs = new ArrayList<>();
        double loadScore = 0.0;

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

        List<ServiceRecommendation> filtered = new ArrayList<>(dropContradictingSizingRecs(recs));
        filtered.sort(Comparator.comparingInt(ServiceRecommendation::ruleId));
        return new ContainerRecsResult(filtered, loadScore);
    }

    /**
     * Тип инфры для сервиса: если запрос явно указывает {@code infra_type} — используем его, иначе
     * берём «по умолчанию» из батч-заглядки {@link AnalysisContextBatchLoader#inferInfraTypeBatch(List)}.
     * Один helper для обеих веток ({@link #analyze} и {@link #resourceManagement}), чтобы они никогда
     * не разъезжались.
     */
    private static String resolveServiceInfra(String requestedInfra, String inferredInfra) {
        if (requestedInfra != null && !requestedInfra.isBlank()) {
            return requestedInfra;
        }
        return inferredInfra;
    }

    /**
     * Загрузить все правила с формулами вместе с их тегами (по rule_id → Set&lt;tag_code&gt;).
     * Извлечено в helper, чтобы и {@link #analyze}, и {@link #resourceManagement} грузили это
     * одинаково (в одной из веток раньше это делалось, в другой — нет, и рекомендации расходились).
     */
    private RulesWithTags loadRulesWithTags() {
        List<RecommendationRule> rules = recommendationRuleRepository.findEnabledWithFormula();
        Map<Integer, Set<String>> ruleTagsById = new HashMap<>();
        for (RecommendationRule r : rules) {
            ruleTagsById.put(r.getId(), new HashSet<>(tagLinkService.ruleTags(r.getId())));
        }
        return new RulesWithTags(rules, ruleTagsById);
    }

    private record RulesWithTags(List<RecommendationRule> rules, Map<Integer, Set<String>> ruleTagsById) {}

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

    /**
     * Для дашборда: ставим в очередь расчёт снэпшота OKD-контейнеров, для которых ещё нет строки в
     * {@code resource_analysis_snapshot}.
     */
    @Transactional
    public void enqueueMissingContainerSnapshotsForProductEnv(
            Integer productId, Integer environmentId, Set<String> effectiveInfra) {
        if (productId == null || environmentId == null) {
            return;
        }
        List<String> serviceInfras =
                List.of(InfraTypeCodes.OKD_CONTAINER, InfraTypeCodes.DOCKER, InfraTypeCodes.KEYCLOAK);
        List<String> selectedService = serviceInfras.stream().filter(effectiveInfra::contains).toList();
        if (selectedService.isEmpty()) {
            return;
        }
        String cat = selectedService.size() == 1 ? selectedService.get(0) : null;
        if (InfraTypeCodes.OKD.equals(cat)) {
            cat = InfraTypeCodes.OKD_CONTAINER;
        }
        List<MonitoredService> services =
                monitoredServiceRepository.findLinkedViaOkdPec(productId, environmentId, cat);
        if (services.isEmpty()) {
            return;
        }
        List<Integer> serviceIds = services.stream().map(MonitoredService::getId).toList();
        Map<Integer, String> inferredInfraByServiceId = contextBatchLoader.inferInfraTypeBatch(serviceIds);
        Set<Integer> present =
                new HashSet<>(
                        resourceAnalysisSnapshotRepository.listContainerIdsWithSnapshot(
                                productId, environmentId));
        OffsetDateTime enqueueFrom = AnalysisWindowDefaults.snapshotFromInclusiveUtc();
        OffsetDateTime enqueueTo = AnalysisWindowDefaults.snapshotToInclusiveUtc();
        PecContext pec = new PecContext(productId, environmentId);
        for (MonitoredService svc : services) {
            String svcInfra =
                    resolveServiceInfra(null, inferredInfraByServiceId.get(svc.getId()));
            if (svcInfra == null || !effectiveInfra.contains(svcInfra.toLowerCase(Locale.ROOT))) {
                continue;
            }
            if (present.contains(svc.getId())) {
                continue;
            }
            Integer ctId =
                    pec.productId() != null && pec.environmentId() != null
                            ? contextBatchLoader.resolveOkdContainerCollectTargetId(
                                    svc.getId(), pec.productId(), pec.environmentId())
                            : null;
            if (ctId == null) {
                continue;
            }
            if (InfraTypeCodes.OKD_CONTAINER.equalsIgnoreCase(svcInfra)) {
                analysisSnapshotRepository.enqueueRunForceOkdContainer(
                        svc.getId(),
                        ctId,
                        enqueueFrom,
                        enqueueTo,
                        pec.productId(),
                        pec.environmentId(),
                        "");
            }
        }
    }
}

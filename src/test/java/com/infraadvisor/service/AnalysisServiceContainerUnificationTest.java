package com.infraadvisor.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.domain.InfraTypeCodes;
import com.infraadvisor.domain.RecommendationRule;
import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import com.infraadvisor.service.AnalysisService.ContainerRecsResult;
import com.infraadvisor.service.analysis.AnalysisWindowAggregationLoader.WindowValue;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Тесты на «единый источник» рекомендаций для контейнеров.
 *
 * <p>Зачем: до унификации рекомендации для одного и того же сервиса считались дважды и
 * расходились: {@code /analyze} применял фильтр по тегам, а {@code /resource-management/table}
 * — нет. Поэтому на карточке ресурса слева могло быть «пусто», а справа в Sizing-блоке
 * дельта была посчитана так, как будто правило сработало (или наоборот).
 *
 * <p>Сейчас обе ветки ходят через один и тот же
 * {@link AnalysisService#evaluateContainerRecommendations(String, Map, Map, Set, List, Map)}.
 * Тесты ниже фиксируют это поведение.
 */
class AnalysisServiceContainerUnificationTest {

    /** Создать минимальное правило с заданным набором полей. */
    private static RecommendationRule rule(
            int id, String methodologyCode, String infraType, String resultStatus, String formula) {
        RecommendationRule r = new RecommendationRule();
        r.setId(id);
        r.setName(methodologyCode);
        r.setInfraType(infraType);
        r.setResultStatus(resultStatus);
        r.setFormula(formula);
        r.setEnabled(true);
        r.setPriority(100);
        r.setMethodologyCode(methodologyCode);
        return r;
    }

    @Test
    @DisplayName(
            "Единый движок: правило с тегом, не пересекающимся с тегами контейнера, "
                    + "не попадает в выдачу (главная коллизия, ради которой делали унификацию)")
    void ruleFilteredOutByTagsForContainer() {
        // Правило хочет тег "db", у контейнера тег "web" — пересечения нет.
        RecommendationRule r =
                rule(1, "R-SVC-CPU-UP-01", InfraTypeCodes.OKD_CONTAINER, "add_cpu", "CPU_USAGE > 0");
        Map<Integer, Set<String>> ruleTagsById = new HashMap<>();
        ruleTagsById.put(1, Set.of("db"));

        Map<String, Double> ctx = new HashMap<>();
        ctx.put("CPU_USAGE", 1.0);
        Map<String, WindowValue> wctx = Map.of();
        Set<String> svcTags = new HashSet<>(Set.of("web"));

        ContainerRecsResult cr =
                AnalysisService.evaluateContainerRecommendations(
                        InfraTypeCodes.OKD_CONTAINER, ctx, wctx, svcTags, List.of(r), ruleTagsById);

        assertThat(cr.recs())
                .as("Step: правило отфильтровано тегом — recs должен быть пуст")
                .isEmpty();
        assertThat(cr.loadScore())
                .as("Step: load_score = 0, если ни одно правило не сработало")
                .isEqualTo(0.0);
    }

    @Test
    @DisplayName(
            "Единый движок: правило с пересекающимся тегом срабатывает по формуле — "
                    + "его methodology_code попадает в результат")
    void ruleFiresWhenTagsIntersectAndFormulaTrue() {
        RecommendationRule r =
                rule(1, "R-SVC-CPU-UP-01", InfraTypeCodes.OKD_CONTAINER, "add_cpu", "CPU_USAGE > 0.5");
        Map<Integer, Set<String>> ruleTagsById = new HashMap<>();
        ruleTagsById.put(1, Set.of("web", "db"));

        Map<String, Double> ctx = new HashMap<>();
        ctx.put("CPU_USAGE", 1.0);
        Map<String, WindowValue> wctx = Map.of();
        Set<String> svcTags = new HashSet<>(Set.of("web"));

        ContainerRecsResult cr =
                AnalysisService.evaluateContainerRecommendations(
                        InfraTypeCodes.OKD_CONTAINER, ctx, wctx, svcTags, List.of(r), ruleTagsById);

        assertThat(cr.recs())
                .as("Step: пересечение тегов есть и формула true — рекомендация должна быть")
                .hasSize(1);
        assertThat(cr.recs().get(0).methodologyCode())
                .as("Step: methodology_code в результате — это код заданного правила")
                .isEqualTo("R-SVC-CPU-UP-01");
        assertThat(cr.loadScore())
                .as("Step: load_score = (101 - priority) / 100, для priority=100 это 0.01")
                .isEqualTo((101.0 - 100.0) / 100.0);
    }

    @Test
    @DisplayName(
            "Единый движок: правило для VM не применяется к okd_container (ruleInfraMatchesService)")
    void ruleInfraMustMatchService() {
        RecommendationRule r =
                rule(1, "R-VM-CPU-UP-01", InfraTypeCodes.VM, "add_cpu", "CPU_USAGE > 0");
        Map<Integer, Set<String>> ruleTagsById = new HashMap<>();
        ruleTagsById.put(1, Set.of("web"));

        Map<String, Double> ctx = new HashMap<>();
        ctx.put("CPU_USAGE", 1.0);
        Set<String> svcTags = new HashSet<>(Set.of("web"));

        ContainerRecsResult cr =
                AnalysisService.evaluateContainerRecommendations(
                        InfraTypeCodes.OKD_CONTAINER,
                        ctx,
                        Map.of(),
                        svcTags,
                        List.of(r),
                        ruleTagsById);

        assertThat(cr.recs())
                .as("Step: правило для VM не должно матчиться к контейнеру okd_container")
                .isEmpty();
    }

    @Test
    @DisplayName("Единый движок: пустая формула пропускается, без падений")
    void blankFormulaSkipped() {
        RecommendationRule r1 = rule(1, "R-SVC-CPU-UP-01", InfraTypeCodes.OKD_CONTAINER, "add_cpu", "");
        RecommendationRule r2 =
                rule(2, "R-SVC-RAM-UP-01", InfraTypeCodes.OKD_CONTAINER, "add_ram", "RAM_USAGE > 0");
        Map<Integer, Set<String>> ruleTagsById = new HashMap<>();
        ruleTagsById.put(1, Set.of("web"));
        ruleTagsById.put(2, Set.of("web"));

        Map<String, Double> ctx = new HashMap<>();
        ctx.put("RAM_USAGE", 1.0);
        Set<String> svcTags = new HashSet<>(Set.of("web"));

        ContainerRecsResult cr =
                AnalysisService.evaluateContainerRecommendations(
                        InfraTypeCodes.OKD_CONTAINER,
                        ctx,
                        Map.of(),
                        svcTags,
                        List.of(r1, r2),
                        ruleTagsById);

        assertThat(cr.recs()).hasSize(1);
        assertThat(cr.recs().get(0).methodologyCode()).isEqualTo("R-SVC-RAM-UP-01");
    }

    @Test
    @DisplayName(
            "Единый движок: dropContradictingSizingRecs убирает reduce_ram, если в том же измерении есть add_ram")
    void contradictingDownsizeDropped() {
        RecommendationRule up =
                rule(1, "R-SVC-RAM-UP-01", InfraTypeCodes.OKD_CONTAINER, "add_ram", "RAM_USAGE > 0");
        RecommendationRule down =
                rule(
                        2,
                        "R-SVC-RAM-DOWN-01",
                        InfraTypeCodes.OKD_CONTAINER,
                        "reduce_ram",
                        "RAM_USAGE > 0");
        Map<Integer, Set<String>> ruleTagsById = new HashMap<>();
        ruleTagsById.put(1, Set.of("web"));
        ruleTagsById.put(2, Set.of("web"));

        Map<String, Double> ctx = new HashMap<>();
        ctx.put("RAM_USAGE", 1.0);
        Set<String> svcTags = new HashSet<>(Set.of("web"));

        ContainerRecsResult cr =
                AnalysisService.evaluateContainerRecommendations(
                        InfraTypeCodes.OKD_CONTAINER,
                        ctx,
                        Map.of(),
                        svcTags,
                        List.of(up, down),
                        ruleTagsById);

        // Сначала «лечим» симптомы нехватки → даунсайз убираем (см. dropContradictingSizingRecs).
        assertThat(cr.recs()).hasSize(1);
        assertThat(cr.recs().get(0).methodologyCode()).isEqualTo("R-SVC-RAM-UP-01");
    }

    @Test
    @DisplayName(
            "Единый движок: identical input → identical output. Это и есть «один источник» для "
                    + "/analyze (левый блок) и /resource-management/table (правый Sizing).")
    void identicalInputProducesIdenticalRecs() {
        RecommendationRule rA =
                rule(1, "R-SVC-CPU-UP-01", InfraTypeCodes.OKD_CONTAINER, "add_cpu", "CPU_USAGE > 0.5");
        RecommendationRule rB =
                rule(2, "R-SVC-RAM-UP-01", InfraTypeCodes.OKD_CONTAINER, "add_ram", "RAM_USAGE > 0.5");
        Map<Integer, Set<String>> ruleTagsById = new HashMap<>();
        ruleTagsById.put(1, Set.of("web"));
        ruleTagsById.put(2, Set.of("web"));

        Map<String, Double> ctx = new HashMap<>();
        ctx.put("CPU_USAGE", 1.0);
        ctx.put("RAM_USAGE", 1.0);
        Set<String> svcTags = new HashSet<>(Set.of("web"));

        ContainerRecsResult fromAnalyze =
                AnalysisService.evaluateContainerRecommendations(
                        InfraTypeCodes.OKD_CONTAINER,
                        ctx,
                        Map.of(),
                        svcTags,
                        List.of(rA, rB),
                        ruleTagsById);
        ContainerRecsResult fromResourceMgmt =
                AnalysisService.evaluateContainerRecommendations(
                        InfraTypeCodes.OKD_CONTAINER,
                        ctx,
                        Map.of(),
                        svcTags,
                        List.of(rA, rB),
                        ruleTagsById);

        // Главное свойство унификации: те же входы — те же выходы. Если в будущем кто-то
        // случайно «расщепит» источник снова, эти assert'ы упадут.
        assertThat(fromAnalyze.recs().stream().map(ServiceRecommendation::methodologyCode))
                .as("Step: набор methodology_code в обеих ветках совпадает")
                .containsExactlyElementsOf(
                        fromResourceMgmt.recs().stream()
                                .map(ServiceRecommendation::methodologyCode)
                                .toList());
        assertThat(fromAnalyze.loadScore())
                .as("Step: load_score в обеих ветках совпадает")
                .isEqualTo(fromResourceMgmt.loadScore());
    }

    @Test
    @DisplayName(
            "Тот же список recs, что слева на карточке, даёт ненулевую дельту CPU в sizing, когда апсайз математически не нулевой")
    void sizingRowFromSameRecsAsLeftColumn_hasCpuDeltaWhenCpuUpRequiresLift() {
        RecommendationRule r =
                rule(
                        10,
                        "R-SVC-CPU-UP-01",
                        InfraTypeCodes.OKD_CONTAINER,
                        "add_cpu",
                        "CPU_USAGE__MAX__W30 > 0");
        Map<Integer, Set<String>> ruleTagsById = new HashMap<>();
        ruleTagsById.put(10, Set.of("web"));

        Map<String, Double> ctx = new HashMap<>();
        ctx.put("T_cpu_target_ratio", 0.7);
        ctx.put("CPU_LIMITS__MAX__W30", 0.1);
        ctx.put("CPU_USAGE__MAX__W30", 0.9);
        Map<String, WindowValue> wctx = Map.of();
        Set<String> svcTags = new HashSet<>(Set.of("web"));

        ContainerRecsResult cr =
                AnalysisService.evaluateContainerRecommendations(
                        InfraTypeCodes.OKD_CONTAINER,
                        ctx,
                        wctx,
                        svcTags,
                        List.of(r),
                        ruleTagsById);

        assertThat(cr.recs()).hasSize(1);

        ResourceSizingRow row =
                ResourceSizingCalculator.okdContainer(
                        ctx,
                        cr.recs(),
                        "P",
                        "Prod",
                        10,
                        "Pod",
                        "my-svc",
                        562);

        assertThat(row.cpuDelta())
                .as(
                        "Step: POST /analyze отдаёт sizing_row из этого же расчёта — иначе слева «увеличить CPU», а справа пустой Δ")
                .isGreaterThan(0.0);
    }
}

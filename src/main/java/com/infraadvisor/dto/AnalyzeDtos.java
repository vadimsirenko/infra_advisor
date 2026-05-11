package com.infraadvisor.dto;

import java.util.List;

/** DTO анализа и таблицы «Управление ресурсами». */
public class AnalyzeDtos {

    public record AnalyzeRequest(
            String fromTs,
            String toTs,
            Integer serviceId,
            Integer productId,
            Integer environmentId,
            String infraType,
            Integer okdId,
            Integer virtualMachineId,
            Integer collectTargetId) {}

    /** Ответ анализа для ресурса (OKD/VM) без service_id. */
    public record ResourceAnalysisResult(
            String infraType,
            Integer okdId,
            Integer virtualMachineId,
            Integer collectTargetId,
            List<ServiceRecommendation> recommendations,
            double loadScore,
            boolean hasIssues) {}

    /** Одна подставленная в формулу переменная (метрика → число после агрегации). */
    public record FormulaContextEntry(String key, double value) {}

    public record ServiceRecommendation(
            int ruleId,
            String ruleName,
            /** Код из METHODOLOGY.v2 / YAML (R-…-01), если задан в каталоге правил. */
            String methodologyCode,
            String resultStatus,
            String description,
            String formula,
            List<FormulaContextEntry> formulaContext,
            /** Оценка уверенности: high/medium/low (см. START_LIMITS.md, приложение про Confidence). */
            String confidence,
            /** Сколько суток данных реально использовано (минимум по всем окнам в правиле). */
            int dataDays,
            /** Сколько суток нужно по методологии/правилу (минимум по всем окнам в правиле). */
            int dataDaysNeeded,
            /** Активные gate-правила, из-за которых даунсайз нельзя считать безопасным (только VM). */
            List<String> blockedBy,
            /** Доп. пояснение (например при блокировке gate). */
            String notes) {

        public ServiceRecommendation {
            blockedBy = blockedBy == null ? List.of() : List.copyOf(blockedBy);
        }
    }

    public record ServiceAnalysisResult(
            int serviceId,
            String serviceCode,
            String serviceName,
            String infraType,
            Integer productId,
            Integer environmentId,
            List<ServiceRecommendation> recommendations,
            double loadScore,
            boolean hasIssues,
            /**
             * As-Is / To-Be / Δ для карточки контейнера: считается из того же {@code ctx} и списка
             * {@code recommendations}, что и левая колонка (без второго запроса в «Управление ресурсами»).
             */
            ResourceSizingRow sizingRow) {}

    /**
     * Запрос таблицы sizing.
     *
     * <p>Если {@code useLatestAnalysisSnapshots=true}, для VM/OKD берётся последний успешный снапшот по каждому
     * объекту (даты в запросе игнорируются). Для контейнеров при этом используется скользящее окно по умолчанию
     * на сервере (см. {@link com.infraadvisor.service.AnalysisService#resourceManagement}).
     *
     * <p>Если {@code useLatestAnalysisSnapshots} не задан или {@code false} — {@code fromTs}/{@code toTs} обязательны.
     */
    public record ResourceManagementRequest(
            String fromTs,
            String toTs,
            Integer productId,
            Integer environmentId,
            List<String> infraTypes,
            Boolean onlyWithRecommendations,
            Boolean useLatestAnalysisSnapshots) {}

    /** Результат «живого» анализа ресурса без записи в снапшот (карточка: другой период по кнопке «Обновить»). */
    public record ResourceAnalysisPreviewResult(
            String infraType,
            Integer okdId,
            Integer virtualMachineId,
            Integer collectTargetId,
            List<ServiceRecommendation> recommendations,
            double loadScore,
            boolean hasIssues,
            ResourceSizingRow sizingRow) {

        public ResourceAnalysisPreviewResult {
            recommendations = recommendations == null ? List.of() : List.copyOf(recommendations);
        }
    }

    /** Запуск сводки дашборда: снапшоты VM/OKD + при необходимости контейнерный анализ с окном по умолчанию на сервере. */
    public record DashboardAnalysisRunRequest(Integer productId, Integer environmentId, List<String> infraTypes) {}

    /**
     * Одна карточка дашборда (тот же смысл полей, что собирает фронт из /analyze и снапшотов).
     *
     * <p>{@code kind}: {@code container} или {@code resource}.
     */
    public record DashboardAnalysisCard(
            String kind,
            String cardKey,
            String infraType,
            Integer productId,
            Integer environmentId,
            String titleCode,
            String titleName,
            Integer serviceId,
            String resourceType,
            Integer resourceId,
            double loadScore,
            boolean hasIssues,
            /** As-Is / To-Be / Δ из того же снапшота, что и рекомендации (для подписи на карточке). */
            ResourceSizingRow sizingRow,
            List<ServiceRecommendation> recommendations) {

        public DashboardAnalysisCard {
            recommendations = recommendations == null ? List.of() : List.copyOf(recommendations);
        }
    }

    /**
     * Одна строка: CPU в ядрах; RAM и HDD в GiB (1024-based), для контейнера HDD — ephemeral storage.
     *
     * <p>Для VM и OKD namespace в основных полях — округлённый вывод (As-Is к целым, дельта к целым «к нулю»).
     * Поля {@code *Exact} — сырьё до отображаемого округления; для контейнеров всегда {@code null}.
     */
    public record ResourceSizingRow(
            String productCode,
            String productName,
            Integer environmentId,
            String resourceType,
            String resourceName,
            Double cpuAsIs,
            Double cpuToBe,
            Double cpuDelta,
            Double ramAsIs,
            Double ramToBe,
            Double ramDelta,
            Double hddAsIs,
            Double hddToBe,
            Double hddDelta,
            /** Для перехода на карточку: те же значения, что в {@code $store.nav.goResource(type, id, ...)}. */
            String resourceCardType,
            Integer resourceCardId,
            Double cpuAsIsExact,
            Double cpuToBeExact,
            Double cpuDeltaExact,
            Double ramAsIsExact,
            Double ramToBeExact,
            Double ramDeltaExact,
            Double hddAsIsExact,
            Double hddToBeExact,
            Double hddDeltaExact) {}
}

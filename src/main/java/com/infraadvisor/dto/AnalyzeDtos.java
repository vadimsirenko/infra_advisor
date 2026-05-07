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
            boolean hasIssues) {}

    /**
     * Запрос таблицы sizing. Даты обязательны; продукт и контур — нет ({@code null} = без ограничения). Типы инфры
     * {@code null} — все типы.
     */
    public record ResourceManagementRequest(
            String fromTs,
            String toTs,
            Integer productId,
            Integer environmentId,
            List<String> infraTypes,
            Boolean onlyWithRecommendations) {}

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

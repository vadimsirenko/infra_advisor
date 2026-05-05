package com.infraadvisor.dto;

import java.util.List;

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
            String resultStatus,
            String description,
            String formula,
            List<FormulaContextEntry> formulaContext) {}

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
}

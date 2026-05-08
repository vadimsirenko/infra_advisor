package com.infraadvisor.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.infraadvisor.domain.CollectorRunLog;
import com.infraadvisor.domain.RecommendationRule;
import com.infraadvisor.domain.RuleThreshold;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * DTO для {@code OpsWebController}: правила рекомендаций, история запусков сборщика.
 *
 * <p>Jackson с {@code SNAKE_CASE} — имена в JSON как у прежних сущностей.
 */
public final class OpsDtos {

    private OpsDtos() {}

    public record RecommendationRuleRow(
            int id,
            String name,
            String infraType,
            String resultStatus,
            String formula,
            String description,
            int priority,
            boolean enabled,
            String methodologyCode,
            List<String> tags) {}

    /** Создание правила (POST): обязательны имя, тип инфры и статус результата. */
    public record RecommendationRuleCreateRequest(
            String name,
            String infraType,
            String resultStatus,
            String formula,
            String description,
            Integer priority,
            Boolean enabled,
            String methodologyCode) {}

    /**
     * Частичное обновление (PUT): поле {@link JsonNode} равно {@code null}, если ключа в JSON не было — тогда
     * соответствующее свойство правила не меняем.
     */
    public record RecommendationRulePatchBody(
            JsonNode name,
            JsonNode infraType,
            JsonNode resultStatus,
            JsonNode formula,
            JsonNode description,
            JsonNode priority,
            JsonNode enabled,
            JsonNode methodologyCode) {}

    public record RuleThresholdRow(
            String code,
            String name,
            String description,
            double value,
            double defaultValue,
            Instant updatedAt) {}

    /** Частичное обновление порога: пока разрешаем менять только value. */
    public record RuleThresholdPatchBody(JsonNode value) {}

    public static void applyRuleThresholdPatch(RuleThreshold ex, RuleThresholdPatchBody p) {
        if (p.value() != null) {
            if (p.value().isNull()) {
                throw new IllegalArgumentException("value не может быть null");
            }
            ex.setValue(p.value().asDouble());
        }
        ex.setUpdatedAt(Instant.now());
    }

    public static RuleThresholdRow fromThreshold(RuleThreshold t) {
        return new RuleThresholdRow(
                t.getCode(),
                t.getName(),
                t.getDescription(),
                t.getValue() != null ? t.getValue() : 0.0,
                t.getDefaultValue() != null ? t.getDefaultValue() : 0.0,
                t.getUpdatedAt());
    }

    public static void applyRecommendationRulePatch(RecommendationRule ex, RecommendationRulePatchBody p) {
        if (p.name() != null) {
            ex.setName(p.name().asText());
        }
        if (p.infraType() != null) {
            ex.setInfraType(p.infraType().asText());
        }
        if (p.resultStatus() != null) {
            ex.setResultStatus(p.resultStatus().asText());
        }
        if (p.formula() != null) {
            ex.setFormula(p.formula().isNull() ? null : p.formula().asText());
        }
        if (p.description() != null) {
            ex.setDescription(p.description().isNull() ? null : p.description().asText());
        }
        if (p.priority() != null && !p.priority().isNull()) {
            ex.setPriority(p.priority().asInt());
        }
        if (p.enabled() != null) {
            ex.setEnabled(p.enabled().asBoolean());
        }
        if (p.methodologyCode() != null) {
            ex.setMethodologyCode(p.methodologyCode().isNull() ? null : p.methodologyCode().asText());
        }
    }

    public static RecommendationRuleRow fromRule(RecommendationRule r) {
        return fromRule(r, List.of());
    }

    public static RecommendationRuleRow fromRule(RecommendationRule r, List<String> tags) {
        return new RecommendationRuleRow(
                r.getId(),
                r.getName(),
                r.getInfraType(),
                r.getResultStatus(),
                r.getFormula(),
                r.getDescription(),
                r.getPriority() != null ? r.getPriority() : 100,
                Boolean.TRUE.equals(r.getEnabled()),
                r.getMethodologyCode(),
                tags != null ? tags : List.of());
    }

    /** Одна строка журнала {@code collector_run_log} для UI/мониторинга. */
    public record CollectorRunLogRow(
            int id,
            /** Тип задания: metrics (сбор метрик) или analysis (анализ). */
            String taskType,
            String collectorType,
            /** Подпись для колонки «Источник»: «Запрос метрик» или «Собрать все». */
            String triggerSource,
            int days,
            LocalDate dateSliceFrom,
            LocalDate dateSliceTo,
            String infraType,
            Instant startedAt,
            Instant iterationFinishedAt,
            Instant completedAt,
            String status,
            int serviceMetricsCount,
            int appMetricsCount,
            String errorMessage,
            Integer productId,
            Integer containerId,
            Integer environmentId,
            Integer okdId,
            Integer virtualMachineId,
            Integer metricId) {}

    /**
     * Очистка журнала запусков коллектора.
     *
     * <p>Правила:
     * <ul>
     *   <li>Удаляем только записи, у которых {@code started_at < started_before} (по UTC).</li>
     *   <li>По умолчанию {@code running} не удаляем, даже если он передан в {@code statuses}.</li>
     *   <li>Для реального удаления требуется {@code confirm_text=DELETE}. Для предпросмотра используйте {@code dry_run=true}.</li>
     * </ul>
     */
    public record CollectorRunsCleanupRequest(
            LocalDate startedBefore,
            List<String> statuses,
            Boolean forceDeleteRunning,
            String confirmText,
            Boolean dryRun) {}

    /** Результат очистки журнала: либо предпросмотр (to_delete), либо удаление (deleted). */
    public record CollectorRunsCleanupResult(int toDelete, int deleted) {}

    /** KPI по журналу запусков коллекторов (обычно за последние 24 часа). */
    public record CollectorRunsStats(
            int queued,
            int running,
            int success,
            int failed,
            double avgDurationSec) {}

    /** Одна ошибка воркера для конкретного run_id (collector_run_errors). */
    public record CollectorRunErrorRow(
            long id,
            int runId,
            Integer metricId,
            Integer collectTargetId,
            String message,
            Instant createdAt) {}

    public static CollectorRunLogRow fromCollectorRun(CollectorRunLog e) {
        return new CollectorRunLogRow(
                e.getId(),
                e.getTaskType(),
                e.getCollectorType(),
                triggerSourceLabel(e.getTriggerSource()),
                e.getDays() != null ? e.getDays() : 0,
                e.getDateSliceFrom(),
                e.getDateSliceTo(),
                e.getInfraType(),
                e.getStartedAt(),
                e.getIterationFinishedAt(),
                e.getCompletedAt(),
                e.getStatus(),
                e.getServiceMetricsCount() != null ? e.getServiceMetricsCount() : 0,
                e.getAppMetricsCount() != null ? e.getAppMetricsCount() : 0,
                e.getErrorMessage(),
                e.getProductId(),
                e.getContainerId(),
                e.getEnvironmentId(),
                e.getOkdId(),
                e.getVirtualMachineId(),
                e.getMetricId());
    }

    /**
     * Текст для UI: плановый сбор по группам — «Собрать все», точечный запуск — «Запрос метрик».
     *
     * <p>В таблице хранятся короткие коды ({@code ui}, {@code cron}, {@code date_range}, {@code cli}).
     */
    private static String triggerSourceLabel(String raw) {
        if (raw == null || raw.isBlank()) {
            return "Запрос метрик";
        }
        return switch (raw) {
            case "cron", "date_range" -> "Собрать все";
            case "analysis_all" -> "Запуск анализа (все)";
            case "analysis" -> "Запуск анализа";
            default -> "Запрос метрик";
        };
    }
}

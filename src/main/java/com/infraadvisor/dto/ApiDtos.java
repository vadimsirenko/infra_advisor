package com.infraadvisor.dto;

import java.util.List;

/**
 * DTO для "простых" API ответов.
 *
 * <p>В проекте включён Jackson SNAKE_CASE.
 */
public final class ApiDtos {

    private ApiDtos() {}

    public record VersionResponse(int version) {}

    /** Зарезервировано под расширения UI; делитель сырого значения — {@code metric_catalog.metric_coeff}. */
    public record UiConfigResponse() {}

    public record HandlerTypeRow(String code, String name, String description) {}

    public record AggregationPolicyRow(String code, String description) {}

    public record InfraTypeRow(String code, String name, String description, String defaultHandlerType) {}

    public record MetricProbeRow(
            Integer metricId,
            String metricCode,
            String infraType,
            String handlerType,
            String payload,
            Integer httpStatus,
            boolean hasData,
            String error) {}

    public record KeycloakPivotResponse(List<String> dates, List<KeycloakPivotRow> rows, List<String> users) {}

    /** Одна ячейка пивота: календарный день (ISO yyyy-MM-dd) и число (уники / флаг активности). */
    public record KeycloakPivotDayValue(String date, int value) {}

    public record KeycloakPivotRow(
            int productId,
            String productName,
            String envName,
            String url,
            String userName,
            List<KeycloakPivotDayValue> dailyValues) {}

    public record KeycloakUsersSummaryResponse(List<KeycloakUsersSummaryRow> rows) {}

    public record KeycloakUsersSummaryRow(
            int productId,
            String productName,
            String envName,
            String url,
            List<String> users) {}

    public record CollectorUiItem(String hint, String examplePayload) {}

    /** Элемент справочника UI для страницы проверки сборщиков (ключ — {@code collector}). */
    public record CollectorUiEntry(String collector, CollectorUiItem item) {}

    /** Ответ {@code GET /collector/test-ui}: упорядоченный список подсказок по типам сборщиков. */
    public record CollectorUiResponse(List<CollectorUiEntry> items) {}

    /**
     * Описание одной задачи для планового сборщика (CronJob):
     *
     * <p>Что собрать:
     * - какую метрику (metric_id),
     * - для какой цели (collect_target_id),
     * - с каким шагом (step_sec).
     */
    public record CollectorTaskRow(int collectTargetId, int metricId, int stepSec) {}

    /** Ответ {@code GET /collector/tasks}: список задач планового сборщика. */
    public record CollectorTasksResponse(List<CollectorTaskRow> tasks) {}

    /**
     * Группа для планового сборщика:
     *
     * <p>Одна группа = одна метрика (metric_id) + один scope (что именно “объединяем” в пачку).
     *
     * <p>Правило (как договорились):
     * - okd / okd_container: scope_id = okd_id
     * - vm: scope_id = product_environment_id
     */
    public record CollectorGroupRow(
            String infraType,
            int metricId,
            String scopeType,
            int scopeId,
            int stepSec,
            int membersCount) {}

    /** Ответ {@code GET /collector/groups}: список групп и их размеры. */
    public record CollectorGroupsResponse(List<CollectorGroupRow> groups) {}

    /** Одна строка ошибки валидации тела запроса (для {@code ProblemDetail.properties.errors}). */
    public record ValidationFieldError(String field, String message, Object rejected) {}

    /** Одна строка ошибки Bean Validation на параметрах (для {@code ProblemDetail.properties.errors}). */
    public record ConstraintViolationItem(String path, String message, Object invalid) {}

    public record CollectorProbeRequest(String collector, String payload) {}

    public record CollectorProbeResponse(String collector, Integer httpStatus, String body, String error) {}
}


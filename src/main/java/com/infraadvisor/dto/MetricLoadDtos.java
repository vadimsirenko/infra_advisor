package com.infraadvisor.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public final class MetricLoadDtos {

    private MetricLoadDtos() {}

    /** Запрос загрузки одной метрики за период. */
    @Schema(name = "MetricLoadRequest", description = "Тело POST /metric/load: одна метрика из Prometheus за интервал.")
    public record MetricLoadRequest(
            @Schema(
                    name = "metric_id",
                    description = "ID строки в metric_catalog; загрузка поддерживается только для handler_type=prometheus.",
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    example = "1")
            @JsonProperty("metric_id")
            Integer metricId,
            @Schema(
                    name = "collect_target_id",
                    description = "Если задан — цель сбора берётся по ID из collect_target (альтернатива паре infra_type + объект).")
            @JsonProperty("collect_target_id")
            Integer collectTargetId,
            @Schema(
                    name = "infra_type",
                    description = "Тип инфраструктуры цели: okd_container, docker, vm или okd (если нет collect_target_id).")
            @JsonProperty("infra_type")
            String infraType,
            @Schema(name = "container_id", description = "Обязателен для infra_type=okd_container или docker.")
            @JsonProperty("container_id")
            Integer containerId,
            @Schema(name = "virtual_machine_id", description = "Обязателен для infra_type=vm.")
            @JsonProperty("virtual_machine_id")
            Integer virtualMachineId,
            @Schema(name = "okd_id", description = "Обязателен для infra_type=okd.")
            @JsonProperty("okd_id")
            Integer okdId,
            @Schema(
                    name = "from_ts",
                    description = "Начало интервала, ISO-8601 (например 2026-04-01T00:00:00Z).",
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    example = "2026-04-01T00:00:00Z")
            @JsonProperty("from_ts")
            String fromTs,
            @Schema(
                    name = "to_ts",
                    description = "Конец интервала, ISO-8601; должен быть >= from_ts.",
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    example = "2026-04-01T01:00:00Z")
            @JsonProperty("to_ts")
            String toTs,
            @Schema(
                    name = "step_sec",
                    description = "Шаг range query в секундах (по умолчанию 60, макс. 86400).")
            @JsonProperty("step_sec")
            Integer stepSec) {}

    @Schema(name = "MetricLoadResult", description = "Результат загрузки: сколько точек upsert в metrics и статус HTTP Prometheus.")
    public record MetricLoadResult(
            @Schema(name = "points_written", description = "Число записанных/обновлённых строк в metrics.")
            int pointsWritten,
            @Schema(name = "http_status", description = "HTTP-код ответа Prometheus range API.")
            @JsonProperty("http_status")
            int httpStatus,
            @Schema(name = "collect_target_id", description = "ID collect_target, к которому привязаны точки.")
            @JsonProperty("collect_target_id")
            int collectTargetId,
            @Schema(name = "metric_id", description = "ID метрики в metric_catalog.")
            @JsonProperty("metric_id")
            int metricId,
            @Schema(name = "warnings", description = "Предупреждения (например отсутствие response_parse в шаблоне).")
            List<String> warnings) {}
}

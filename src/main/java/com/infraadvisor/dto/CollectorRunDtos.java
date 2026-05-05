package com.infraadvisor.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public final class CollectorRunDtos {

    private CollectorRunDtos() {}

    @Schema(
            name = "CollectorRunRequest",
            description =
                    "Тело POST /collector/run: запуск сбора метрик по фильтрам. "
                            + "Диапазон задаётся как полные дни (from_date..to_date), step для Prometheus фиксируется 86400.")
    public record CollectorRunRequest(
            @Schema(
                    description = "Тип сборщика. Сейчас поддерживается prometheus.",
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    example = "prometheus")
            String collector,
            @Schema(
                    name = "from_date",
                    description = "Дата начала (включительно), YYYY-MM-DD.",
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    example = "2026-04-01")
            @JsonProperty("from_date")
            String fromDate,
            @Schema(
                    name = "to_date",
                    description = "Дата конца (включительно), YYYY-MM-DD.",
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    example = "2026-04-07")
            @JsonProperty("to_date")
            String toDate,
            @Schema(name = "product_id", description = "Фильтр по продукту (опционально).")
            @JsonProperty("product_id")
            Integer productId,
            @Schema(name = "environment_id", description = "Фильтр по контуру (опционально).")
            @JsonProperty("environment_id")
            Integer environmentId,
            @Schema(
                    name = "infra_type",
                    description = "Тип инфраструктуры: okd, vm, okd_container.",
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    example = "vm")
            @JsonProperty("infra_type")
            String infraType,
            @Schema(
                    name = "object_id",
                    description = "ID объекта выбранного типа (container_id / okd_id / virtual_machine_id). Если не задан — по всем объектам по фильтрам.")
            @JsonProperty("object_id")
            Integer objectId,
            @Schema(name = "metric_id", description = "ID метрики (metric_catalog.id). Если не задан — по всем enabled метрикам объекта.")
            @JsonProperty("metric_id")
            Integer metricId) {}

    @Schema(
            name = "CollectorRunResult",
            description = "Результат POST /collector/run: запись в журнале со status=queued; загрузка — в CollectorRunWorker.")
    public record CollectorRunResult(
            @JsonProperty("run_id") Integer runId,
            @JsonProperty("objects_total") int objectsTotal,
            @JsonProperty("metrics_total") int metricsTotal,
            @JsonProperty("points_written") int pointsWritten,
            @JsonProperty("status") String status,
            @JsonProperty("error") String error) {}

    @Schema(
            name = "ScheduledCollectorRunRequest",
            description =
                    "Тело POST /collector/run-scheduled: плановый сбор всех enabled Prometheus-задач (как CronJob). "
                            + "Фильтров по продукту/контуру/метрике нет — только диапазон дней: либо days (последние N календарных дней до сегодня по UTC, включая сегодня), "
                            + "либо явный интервал from_date..to_date (включительно, YYYY-MM-DD). Если заданы оба, приоритет у from_date/to_date. "
                            + "Опционально: dry_run.")
    public record ScheduledCollectorRunRequest(
            @Schema(
                    description =
                            "Сколько календарных дней собрать до сегодня (UTC), включая сегодня. "
                                    + "Игнорируется, если заданы from_date и to_date.",
                    example = "7")
            Integer days,
            @Schema(
                    name = "from_date",
                    description =
                            "Начало диапазона (включительно), YYYY-MM-DD. Вместе с to_date заменяет days (удобно для UI).",
                    example = "2026-04-01")
            @JsonProperty("from_date")
            String fromDate,
            @Schema(
                    name = "to_date",
                    description = "Конец диапазона (включительно), YYYY-MM-DD.",
                    example = "2026-04-07")
            @JsonProperty("to_date")
            String toDate,
            @Schema(
                    name = "dry_run",
                    description = "Если true — только посчитать группы и вернуть runs_queued, без записей в collector_run_log.",
                    example = "false")
            @JsonProperty("dry_run")
            Boolean dryRun) {}

    @Schema(
            name = "ScheduledCollectorRunResult",
            description =
                    "По списку групп создаются записи collector_run_log (status=queued); сбор в фоне — CollectorRunWorker. "
                            + "dry_run — только число групп, без INSERT.")
    public record ScheduledCollectorRunResult(
            @Schema(description = "Первый id из run_ids при queued; при dry_run и ошибке — null.")
            @JsonProperty("run_id")
            Integer runId,
            @Schema(description = "Сколько прогонов поставлено в очередь (одна строка журнала = одна группа).")
            @JsonProperty("runs_queued")
            int runsQueued,
            @Schema(description = "Id записей журнала со status=queued.")
            @JsonProperty("run_ids")
            List<Integer> runIds,
            @Schema(description = "queued | dry_run | failed")
            @JsonProperty("status")
            String status,
            @JsonProperty("error") String error) {}
}


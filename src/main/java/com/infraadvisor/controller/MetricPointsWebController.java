package com.infraadvisor.controller;

import com.infraadvisor.domain.MetricPoint;
import com.infraadvisor.dto.InfraDtos;
import com.infraadvisor.dto.InfraDtos.MetricPointRow;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.service.MetricSeriesService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Точки метрик из таблицы {@code metrics}.
 *
 * <p>Вынесено из бывшего {@code InfraWebController}.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Точки метрик", description = "Чтение рядов из таблицы metrics.")
public class MetricPointsWebController {

    private final MetricSeriesService metricSeriesService;

    @Operation(summary = "Список точек метрик из таблицы metrics")
    @OpenApiDoc.QueryGet
    @GetMapping({"/metric", "/metric/"})
    public List<MetricPointRow> listMetricPoints(
            @RequestParam(required = false) Integer serviceId,
            @RequestParam(required = false, name = "service_id") Integer serviceIdSnake,
            @RequestParam(required = false) Integer collectTargetId,
            @RequestParam(required = false, name = "collect_target_id") Integer collectTargetIdSnake,
            @RequestParam(required = false) Integer metricId,
            @RequestParam(required = false, name = "metric_id") Integer metricIdSnake,
            @RequestParam(required = false) String fromTs,
            @RequestParam(required = false, name = "from_ts") String fromTsSnake,
            @RequestParam(required = false) String toTs,
            @RequestParam(required = false, name = "to_ts") String toTsSnake,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "5000") int size) {
        Integer sid = serviceId != null ? serviceId : serviceIdSnake;
        Integer ctId = collectTargetId != null ? collectTargetId : collectTargetIdSnake;
        Integer mid = metricId != null ? metricId : metricIdSnake;
        Instant from = parseInstantLenient(fromTs != null ? fromTs : fromTsSnake, "from_ts");
        Instant to = parseInstantLenient(toTs != null ? toTs : toTsSnake, "to_ts");
        if (from == null || to == null) {
            throw new IllegalArgumentException("from_ts и to_ts обязательны");
        }
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("to_ts должен быть >= from_ts");
        }
        long days = ChronoUnit.DAYS.between(from, to);
        // Ограничение нужно, чтобы не уронить UI/БД слишком большим ответом.
        // Раньше было "≈ 3 месяца", теперь — до 2 лет.
        // Берём 366*2, чтобы покрыть високосный год.
        if (days > 732) {
            throw new IllegalArgumentException("Диапазон дат слишком большой (макс 2 года)");
        }
        if (page < 0) {
            throw new IllegalArgumentException("page должен быть >= 0");
        }
        if (size < 1 || size > 20000) {
            throw new IllegalArgumentException("size должен быть от 1 до 20000");
        }
        List<MetricPoint> raw =
                ctId != null
                        ? metricSeriesService.listByCollectTarget(ctId, mid, from, to, page, size)
                        : metricSeriesService.list(sid, mid, from, to, page, size);
        return raw.stream().map(InfraDtos::fromMetricPoint).collect(Collectors.toList());
    }

    /**
     * UI присылает {@code YYYY-MM-DDTHH:mm:ss} без timezone — Spring не может привязать к {@link Instant}.
     * Интерпретируем такие значения как UTC (совместимо с /analyze).
     */
    private static Instant parseInstantLenient(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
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

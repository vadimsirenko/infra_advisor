package com.infraadvisor.service;

import com.infraadvisor.domain.CollectorRunLog;
import com.infraadvisor.dto.ApiDtos.CollectorGroupRow;
import com.infraadvisor.dto.CollectorRunDtos.ScheduledCollectorRunRequest;
import com.infraadvisor.dto.CollectorRunDtos.ScheduledCollectorRunResult;
import com.infraadvisor.repository.CollectorRunLogRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Плановый сбор «как CronJob»: только постановка в очередь по <b>группам</b> (см. {@link CollectorGroupsService}).
 *
 * <p>Каждая группа → одна строка {@code collector_run_log} со {@code status=queued}. Реальные запросы к Prometheus
 * выполняет {@link CollectorRunWorker} по мере освобождения очереди.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CollectorScheduledRunService {

    private final CollectorGroupsService collectorGroupsService;
    private final CollectorRunLogRepository collectorRunLogRepository;
    private final JdbcTemplate jdbc;

    @Transactional
    public ScheduledCollectorRunResult runScheduled(ScheduledCollectorRunRequest body) {
        boolean dryRun = body != null && Boolean.TRUE.equals(body.dryRun());

        boolean hasRange =
                body != null
                        && body.fromDate() != null
                        && !body.fromDate().isBlank()
                        && body.toDate() != null
                        && !body.toDate().isBlank();

        LocalDate fromDay;
        LocalDate toDay;
        int dayCount;
        String triggerSource;

        if (hasRange) {
            try {
                fromDay = LocalDate.parse(body.fromDate().trim());
                toDay = LocalDate.parse(body.toDate().trim());
            } catch (DateTimeParseException e) {
                return fail("from_date и to_date: формат YYYY-MM-DD");
            }
            if (fromDay.isAfter(toDay)) {
                return fail("from_date не может быть позже to_date");
            }
            dayCount = (int) ChronoUnit.DAYS.between(fromDay, toDay) + 1;
            if (dayCount > 366) {
                return fail("Диапазон не более 366 дней");
            }
            triggerSource = "date_range";
        } else {
            int days = body != null && body.days() != null ? body.days() : 0;
            if (days < 1 || days > 366) {
                return fail("Задайте days от 1 до 366 или пару from_date и to_date (YYYY-MM-DD)");
            }
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            toDay = today;
            fromDay = today.minusDays(days - 1L);
            dayCount = days;
            triggerSource = "cron";
        }

        List<CollectorGroupRow> groups = collectorGroupsService.listPrometheusGroups();
        int n = groups.size();
        if (n == 0) {
            return fail(
                    "Нет групп для планового сбора: нет enabled Prometheus-конфигов или нет collect_target. "
                            + "Проверьте сиды БД или включите метрики в UI.");
        }

        if (dryRun) {
            log.info("run-scheduled dry_run: {} групп, период {}..{}", n, fromDay, toDay);
            return new ScheduledCollectorRunResult(null, n, List.of(), "dry_run", null);
        }

        List<Integer> runIds = new ArrayList<>(n);
        Instant started = Instant.now();
        for (CollectorGroupRow g : groups) {
            CollectorRunLog run = new CollectorRunLog();
            run.setCollectorType("prometheus");
            run.setTaskType("metrics");
            run.setTriggerSource(triggerSource);
            run.setDays(dayCount);
            run.setDateSliceFrom(fromDay);
            run.setDateSliceTo(toDay);
            run.setStartedAt(started);
            run.setStatus("queued");
            run.setInfraType(g.infraType());
            run.setMetricId(g.metricId());
            applyGroupScope(run, g);
            collectorRunLogRepository.save(run);
            runIds.add(run.getId());
        }

        log.info(
                "run-scheduled queued {} group runs (period {}..{}, trigger={})",
                n,
                fromDay,
                toDay,
                triggerSource);

        Integer firstId = runIds.isEmpty() ? null : runIds.get(0);
        return new ScheduledCollectorRunResult(firstId, n, List.copyOf(runIds), "queued", null);
    }

    private void applyGroupScope(CollectorRunLog run, CollectorGroupRow g) {
        String scopeType = g.scopeType() == null ? "" : g.scopeType().trim();
        int scopeId = g.scopeId();
        switch (scopeType) {
            case "okd_id" -> {
                run.setOkdId(scopeId);
                jdbc.query(
                        """
                        SELECT pec.product_id, pec.environment_id
                        FROM okd o
                        JOIN product_environment pec ON pec.id = o.product_environment_id
                        WHERE o.id = ?
                        LIMIT 1
                        """,
                        rs -> {
                            if (rs.next()) {
                                run.setProductId(rs.getObject(1, Integer.class));
                                run.setEnvironmentId(rs.getObject(2, Integer.class));
                            }
                            return null;
                        },
                        scopeId);
            }
            case "product_environment_id" ->
                    jdbc.query(
                            """
                            SELECT product_id, environment_id
                            FROM product_environment
                            WHERE id = ?
                            LIMIT 1
                            """,
                            rs -> {
                                if (rs.next()) {
                                    run.setProductId(rs.getObject(1, Integer.class));
                                    run.setEnvironmentId(rs.getObject(2, Integer.class));
                                }
                                return null;
                            },
                            scopeId);
            default ->
                    log.warn(
                            "Неизвестный scope_type={} для группы infra={}, metric_id={}",
                            scopeType,
                            g.infraType(),
                            g.metricId());
        }
    }

    private static ScheduledCollectorRunResult fail(String error) {
        return new ScheduledCollectorRunResult(null, 0, List.of(), "failed", error);
    }
}


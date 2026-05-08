package com.infraadvisor.service;

import com.infraadvisor.config.AppProperties;
import com.infraadvisor.config.CollectorRunWorkerProperties;
import com.infraadvisor.domain.InfraTypeCodes;
import com.infraadvisor.dto.MetricLoadDtos.MetricLoadRequest;
import com.infraadvisor.repository.MonitoredServiceRepository;
import com.infraadvisor.repository.OkdEntityRepository;
import com.infraadvisor.repository.VirtualMachineEntityRepository;
import com.infraadvisor.service.collector.CollectorRunErrorLogger;
import com.infraadvisor.service.MetricLoadService.ResolvedPrometheus;
import com.infraadvisor.service.prometheus.PrometheusRangeQueryClient;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.transaction.annotation.Transactional;

/**
 * Обработчик очереди collector_run_log:
 * - берёт самый старый queued (SKIP LOCKED)
 * - строит список запросов (metric_id × collect_target_id)
 * - выполняет в 4 потока
 * - ошибки пишет в collector_run_errors, не прерывая обработку остальных метрик.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "collector.run-worker.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class CollectorRunWorker {

    private static final int STEP_SEC = 86400;

    private static final Logger log = LoggerFactory.getLogger(CollectorRunWorker.class);

    private final JdbcTemplate jdbc;
    private final MetricLoadService metricLoadService;
    private final AppProperties appProperties;
    private final CollectorRunWorkerProperties props;
    private final VirtualMachineEntityRepository virtualMachineEntityRepository;
    private final OkdEntityRepository okdEntityRepository;
    private final MonitoredServiceRepository monitoredServiceRepository;
    private final OkdVmMetricCollectService okdVmMetricCollectService;
    private final ServiceCollectInitService serviceCollectInitService;
    private final PrometheusRangeQueryClient prometheusRangeQueryClient;

    private final AsyncTaskExecutor collectorRunWorkerExecutor;

    private final CollectorRunErrorLogger collectorRunErrorLogger;

    /** Ограничение одновременных HTTP к Prometheus (поверх пула потоков). */
    private Semaphore prometheusConcurrency;

    private final AtomicBoolean tickInProgress = new AtomicBoolean(false);

    @PostConstruct
    void initPrometheusConcurrency() {
        int permits = Math.max(1, props.maxConcurrentPrometheusCalls());
        this.prometheusConcurrency = new Semaphore(permits);
        log.info("collector run-worker: max concurrent Prometheus HTTP calls = {}", permits);
    }

    @Scheduled(fixedDelayString = "${collector.run-worker.tick-delay-ms:2000}")
    public void tick() {
        if (!tickInProgress.compareAndSet(false, true)) {
            return;
        }
        try {
            reclaimStaleRunningRuns();
            Integer runId = claimNextRunId();
            if (runId == null) {
                return;
            }
            processRun(runId);
        } catch (Exception ex) {
            log.warn("collector run-worker tick failed: {}", ex.toString());
        } finally {
            tickInProgress.set(false);
        }
    }

    @Transactional
    Integer claimNextRunId() {
        // Claim one queued run, mark it running and return id.
        List<Integer> ids =
                jdbc.query(
                        """
                        SELECT id
                        FROM collector_run_log
                        WHERE status = 'queued'
                          AND task_type = 'metrics'
                        ORDER BY started_at
                        FOR UPDATE SKIP LOCKED
                        LIMIT 1
                        """,
                        (rs, i) -> (Integer) rs.getObject(1));
        Integer id = ids.isEmpty() ? null : ids.get(0);
        if (id == null) return null;
        jdbc.update("UPDATE collector_run_log SET status='running', claimed_at=NOW() WHERE id = ?", id);
        return id;
    }

    /**
     * Зависшие {@code running} (после падения JVM и т.п.): переводим в {@code failed}, чтобы очередь не блокировалась.
     */
    void reclaimStaleRunningRuns() {
        int minutes = props.staleRunningReclaimMinutesOrDefault();
        if (minutes <= 0) {
            return;
        }
        String msg =
                "Автосброс: запись осталась в статусе running дольше "
                        + minutes
                        + " мин после захвата воркером (см. collector.run-worker.stale-running-reclaim-minutes).";
        int n =
                jdbc.update(
                        """
                        UPDATE collector_run_log
                        SET status = 'failed',
                            completed_at = NOW(),
                            error_message = ?
                        WHERE status = 'running'
                          AND claimed_at IS NOT NULL
                          AND claimed_at < (NOW() - (? * INTERVAL '1 minute'))
                        """,
                        msg,
                        minutes);
        if (n > 0) {
            log.warn("collector run-worker: reclaimed {} stale running run(s), threshold {} min", n, minutes);
        }
    }

    void processRun(int runId) {
        CollectorRunSnapshot row =
                jdbc.query(
                                "SELECT * FROM collector_run_log WHERE id = ?",
                                (rs, i) -> {
                                    try {
                                        return mapRunRow(rs);
                                    } catch (Exception ex) {
                                        throw new RuntimeException(ex);
                                    }
                                },
                                runId)
                        .stream()
                        .findFirst()
                        .orElse(null);
        if (row == null) return;

        String infra = row.infraType() == null ? "" : row.infraType().trim().toLowerCase();
        Integer productId = row.productId();
        Integer envId = row.environmentId();
        Integer metricId = row.metricId();
        Integer containerId = row.containerId();
        Integer okdId = row.okdId();
        Integer vmId = row.virtualMachineId();
        LocalDate fromDate = row.dateSliceFrom();
        LocalDate toDate = row.dateSliceTo();

        try {
            if (!Set.of(InfraTypeCodes.OKD, InfraTypeCodes.VM, InfraTypeCodes.OKD_CONTAINER).contains(infra)) {
                failRun(runId, "infra_type должен быть okd, vm или okd_container");
                return;
            }
            if (fromDate == null || toDate == null) {
                failRun(runId, "date_slice_from/date_slice_to обязательны");
                return;
            }

            List<Integer> objectIds =
                    resolveObjectIds(infra, productId, envId, containerId, okdId, vmId, metricId);
            TaskPlan plan = buildPrometheusTasks(infra, objectIds, metricId, productId, envId, okdId);
            List<Task> tasks = plan.tasks();

            int pointsWritten = 0;
            int tasksTotal = tasks.size();
            if (tasksTotal == 0) {
                failRun(
                        runId,
                        describeNoTasks(
                                runId,
                                infra,
                                productId,
                                envId,
                                containerId,
                                okdId,
                                vmId,
                                metricId,
                                objectIds,
                                plan));
                return;
            }

            List<Future<Integer>> futures = new ArrayList<>();
            for (Task t : tasks) {
                futures.add(collectorRunWorkerExecutor.submit(runMetricTask(runId, fromDate, toDate, t)));
            }
            for (Future<Integer> f : futures) {
                try {
                    pointsWritten += f.get();
                } catch (ExecutionException ex) {
                    log.warn(
                            "collector run-worker: task.get() ExecutionException runId={} cause={}",
                            runId,
                            ex.getCause() != null ? ex.getCause().toString() : ex.toString());
                }
            }

            jdbc.update(
                    """
                    UPDATE collector_run_log
                    SET iteration_finished_at = NOW(),
                        completed_at = NOW(),
                        status = 'success',
                        service_metrics_count = ?,
                        app_metrics_count = 0
                    WHERE id = ?
                    """,
                    pointsWritten,
                    runId);
            // Store totals to error_message? keep as-is; UI already shows counts.
        } catch (Exception ex) {
            log.error("Collector run failed. runId={}", runId, ex);
            failRun(runId, "Ошибка выполнения сборщика. См. логи сервера (runId=" + runId + ").");
        }
    }

    private Callable<Integer> runMetricTask(int runId, LocalDate fromDate, LocalDate toDate, Task t) {
        return () -> {
            try {
                prometheusConcurrency.acquire();
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                collectorRunErrorLogger.saveError(
                        runId,
                        t.metricId(),
                        t.collectTargetId(),
                        "",
                        "",
                        "",
                        "Прервано ожидание лимита Prometheus: " + ie.getClass().getSimpleName());
                return 0;
            }
            try {
                String fromTs = fromDate + "T00:00:00";
                String toTs = toDate + "T23:59:59";
                MetricLoadRequest req =
                        new MetricLoadRequest(t.metricId(), t.collectTargetId(), t.infra(), null, null, null, fromTs, toTs, STEP_SEC);
                return metricLoadService.load(req).pointsWritten();
            } catch (Exception ex) {
                // Capture best-effort config + HTTP request/response for VictoriaMetrics/Prometheus.
                try {
                    MetricLoadRequest req =
                            new MetricLoadRequest(
                                    t.metricId(),
                                    t.collectTargetId(),
                                    t.infra(),
                                    null,
                                    null,
                                    null,
                                    fromDate + "T00:00:00",
                                    toDate + "T23:59:59",
                                    STEP_SEC);
                    Resolved rr = resolveForError(req);
                    collectorRunErrorLogger.saveError(
                            runId,
                            t.metricId(),
                            t.collectTargetId(),
                            rr.config(),
                            rr.request(),
                            rr.response(),
                            ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
                } catch (Exception ignored) {
                    collectorRunErrorLogger.saveError(
                            runId,
                            t.metricId(),
                            t.collectTargetId(),
                            "",
                            "",
                            "",
                            ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
                }
                return 0;
            } finally {
                prometheusConcurrency.release();
            }
        };
    }

    private void failRun(int runId, String msg) {
        jdbc.update(
                """
                UPDATE collector_run_log
                SET completed_at = NOW(),
                    status = 'failed',
                    error_message = ?
                WHERE id = ?
                """,
                msg == null ? "" : msg,
                runId);
    }

    /**
     * Поля из {@code collector_run_log}, нужные воркеру (остальные колонки игнорируем).
     *
     * <p>Так проще читать код, чем гонять {@code Map} по строке результата.
     */
    private record CollectorRunSnapshot(
            Integer id,
            String infraType,
            Integer productId,
            Integer environmentId,
            Integer metricId,
            Integer containerId,
            Integer okdId,
            Integer virtualMachineId,
            LocalDate dateSliceFrom,
            LocalDate dateSliceTo) {}

    private static CollectorRunSnapshot mapRunRow(ResultSet rs) throws Exception {
        Date df = rs.getDate("date_slice_from");
        Date dt = rs.getDate("date_slice_to");
        return new CollectorRunSnapshot(
                (Integer) rs.getObject("id"),
                rs.getString("infra_type"),
                (Integer) rs.getObject("product_id"),
                (Integer) rs.getObject("environment_id"),
                (Integer) rs.getObject("metric_id"),
                (Integer) rs.getObject("container_id"),
                (Integer) rs.getObject("okd_id"),
                (Integer) rs.getObject("virtual_machine_id"),
                df == null ? null : df.toLocalDate(),
                dt == null ? null : dt.toLocalDate());
    }

    private List<Integer> resolveObjectIds(
            String infra,
            Integer productId,
            Integer envId,
            Integer containerId,
            Integer okdId,
            Integer vmId,
            Integer metricId) {
        // If specific object is already stored in the log (depending on infra) use it.
        if ("vm".equals(infra) && vmId != null) return List.of(vmId);
        if ("okd".equals(infra) && okdId != null) return List.of(okdId);
        if ("okd_container".equals(infra) && containerId != null) return List.of(containerId);

        // Плановый сбор по группе: все контейнеры OKD с данной метрикой (okd_id + metric_id в журнале).
        if ("okd_container".equals(infra)
                && okdId != null
                && containerId == null
                && metricId != null) {
            return jdbc.query(
                    """
                    SELECT DISTINCT ccc.container_id
                    FROM container_collect_config ccc
                    JOIN okd_pod op ON op.container_id = ccc.container_id AND op.okd_id = ?
                    WHERE ccc.metric_id = ?
                      AND ccc.enabled = TRUE
                      AND ccc.handler_type = 'prometheus'
                    ORDER BY 1
                    """,
                    (rs, i) -> (Integer) rs.getObject(1),
                    okdId,
                    metricId);
        }

        return switch (infra) {
            case "vm" ->
                    virtualMachineEntityRepository.listForFilters(productId, envId).stream()
                            .map(VirtualMachineEntityRepository.VmListRow::getId)
                            .filter(Objects::nonNull)
                            .toList();
            case "okd" ->
                    okdEntityRepository.listForFilters(productId, envId).stream()
                            .map(OkdEntityRepository.OkdListRow::getId)
                            .filter(Objects::nonNull)
                            .toList();
            case "okd_container" ->
                    monitoredServiceRepository.findServiceViewsViaOkdPec(productId, envId).stream()
                            .map(MonitoredServiceRepository.ServiceViewRow::getId)
                            .filter(Objects::nonNull)
                            .toList();
            default -> List.of();
        };
    }

    /**
     * Собирает пары (collect_target, metric) для одного прогона; считает «тихие» пропуски для {@link #describeNoTasks}.
     */
    private TaskPlan buildPrometheusTasks(
            String infra,
            List<Integer> objectIds,
            Integer metricId,
            Integer productId,
            Integer envId,
            Integer okdIdFromRun) {
        List<Task> tasks = new ArrayList<>();
        int objectsConsidered = 0;
        int skippedNoCollectTarget = 0;
        int skippedNoEnabledMetrics = 0;
        for (Integer oid : objectIds) {
            if (oid == null) {
                continue;
            }
            objectsConsidered++;
            Integer ctId = resolveCollectTargetId(infra, oid, productId, envId, okdIdFromRun);
            if (ctId == null) {
                skippedNoCollectTarget++;
                continue;
            }
            List<Integer> mids = resolveEnabledMetricIds(infra, oid, metricId);
            if (mids.isEmpty()) {
                skippedNoEnabledMetrics++;
                continue;
            }
            for (Integer mid : mids) {
                tasks.add(new Task(ctId, mid, infra, oid));
            }
        }
        return new TaskPlan(tasks, objectsConsidered, skippedNoCollectTarget, skippedNoEnabledMetrics);
    }

    private Integer resolveCollectTargetId(
            String infra, int objectId, Integer productId, Integer envId, Integer okdIdFromRun) {
        return switch (infra) {
            case "vm" -> okdVmMetricCollectService.resolveOrInsertVmCollectTarget(objectId);
            case "okd" -> okdVmMetricCollectService.resolveOrInsertOkdCollectTarget(objectId);
            case "okd_container" ->
                    resolveOkdContainerTargetId(objectId, productId, envId, okdIdFromRun);
            default -> null;
        };
    }

    private Integer resolveOkdContainerTargetId(
            int containerId, Integer productId, Integer envId, Integer okdIdFromRun) {
        // Для okd_container collect_target уникален по (okd_id, container_id).
        // Ошибка старого поведения: брать "последний okd_id" по okd_pod без учёта контура —
        // это приводит к тому, что метрики разных namespace попадают в один collect_target_id.
        Integer okdId = okdIdFromRun;
        if (okdId == null && productId != null && envId != null) {
            okdId =
                    jdbc.query(
                                    """
                                    SELECT op.okd_id
                                    FROM okd_pod op
                                    JOIN okd o ON o.id = op.okd_id
                                    JOIN product_environment pe ON pe.id = o.product_environment_id
                                    WHERE op.container_id = ?
                                      AND pe.product_id = ?
                                      AND pe.environment_id = ?
                                    ORDER BY op.id DESC
                                    LIMIT 1
                                    """,
                                    (rs, i) -> (Integer) rs.getObject(1),
                                    containerId,
                                    productId,
                                    envId)
                            .stream()
                            .findFirst()
                            .orElse(null);
        }
        if (okdId == null) {
            // fallback: если контекст контура неизвестен (legacy), берём последний okd_id как раньше
            okdId =
                    jdbc.query(
                                    "SELECT okd_id FROM okd_pod WHERE container_id = ? ORDER BY id DESC LIMIT 1",
                                    (rs, i) -> (Integer) rs.getObject(1),
                                    containerId)
                            .stream()
                            .findFirst()
                            .orElse(null);
        }
        if (okdId != null) {
            Integer id =
                    jdbc.query(
                                    "SELECT id FROM collect_target WHERE infra_type='okd_container' AND okd_id=? AND container_id=? LIMIT 1",
                                    (rs, i) -> (Integer) rs.getObject(1),
                                    okdId,
                                    containerId)
                            .stream()
                            .findFirst()
                            .orElse(null);
            if (id != null) return id;
        }
        // fallback for legacy DBs (unique by container_id)
        return jdbc.query(
                        "SELECT id FROM collect_target WHERE infra_type='okd_container' AND container_id=? LIMIT 1",
                        (rs, i) -> (Integer) rs.getObject(1),
                        containerId)
                .stream()
                .findFirst()
                .orElse(null);
    }

    private List<Integer> resolveEnabledMetricIds(String infra, int objectId, Integer metricId) {
        String table;
        String col;
        switch (infra) {
            case "vm" -> {
                table = "virtual_machine_collect_config";
                col = "virtual_machine_id";
            }
            case "okd" -> {
                table = "okd_collect_config";
                col = "okd_id";
            }
            case "okd_container" -> {
                table = "container_collect_config";
                col = "container_id";
            }
            default -> {
                return metricId != null ? List.of(metricId) : List.of();
            }
        }

        // Всегда сначала init: при metric_id в журнале раньше делали return List.of(metricId) без init — новые VM/OKD без строк в *_collect_config.
        try {
            switch (infra) {
                case "vm" -> okdVmMetricCollectService.initForVirtualMachine(objectId);
                case "okd" -> okdVmMetricCollectService.initForOkd(objectId);
                case "okd_container" -> serviceCollectInitService.initForService(objectId);
                default -> {}
            }
        } catch (Exception ex) {
            log.warn(
                    "collector run-worker: init collect configs failed infra={} objectId={}: {}",
                    infra,
                    objectId,
                    ex.toString());
        }

        if (metricId != null) {
            List<Integer> single =
                    jdbc.query(
                            "SELECT metric_id FROM "
                                    + table
                                    + " WHERE "
                                    + col
                                    + " = ? AND metric_id = ? AND enabled IS TRUE LIMIT 1",
                            (rs, i) -> (Integer) rs.getObject(1),
                            objectId,
                            metricId);
            if (!single.isEmpty()) {
                return List.of(metricId);
            }
            log.warn(
                    "collector run-worker: в журнале metric_id={}, но нет включённого конфига для infra={} objectId={} "
                            + "(после init); собираем все включённые метрики объекта",
                    metricId,
                    infra,
                    objectId);
        }

        List<Integer> ids = queryEnabledMetricIds(table, col, objectId);
        if (!ids.isEmpty()) {
            return ids;
        }

        // Строки Prometheus есть, но все с enabled=false: ON CONFLICT DO NOTHING их не трогает — коллектору нечего делать.
        int totalProm =
                jdbc.queryForObject(
                        "SELECT COUNT(*)::int FROM "
                                + table
                                + " WHERE "
                                + col
                                + " = ? AND handler_type = 'prometheus'",
                        Integer.class,
                        objectId);
        int enabledProm =
                jdbc.queryForObject(
                        "SELECT COUNT(*)::int FROM "
                                + table
                                + " WHERE "
                                + col
                                + " = ? AND handler_type = 'prometheus' AND enabled IS TRUE",
                        Integer.class,
                        objectId);
        if (totalProm > 0 && enabledProm == 0) {
            int n =
                    jdbc.update(
                            "UPDATE "
                                    + table
                                    + " SET enabled = true WHERE "
                                    + col
                                    + " = ? AND handler_type = 'prometheus' AND enabled = false",
                            objectId);
            log.warn(
                    "collector run-worker: для объекта infra={} id={} были выключены все Prometheus-конфиги ({} шт.); "
                            + "включили автоматически, иначе сбор не строит задач.",
                    infra,
                    objectId,
                    n);
            ids = queryEnabledMetricIds(table, col, objectId);
        }
        return ids;
    }

    /**
     * Расширенное сообщение в {@code collector_run_log.error_message}, чтобы по логу было видно фильтры и число
     * объектов без «тихого» continue (например collect_target не найден).
     */
    private String describeNoTasks(
            int runId,
            String infra,
            Integer productId,
            Integer envId,
            Integer containerId,
            Integer okdId,
            Integer vmId,
            Integer metricId,
            List<Integer> objectIds,
            TaskPlan plan) {
        StringBuilder sb = new StringBuilder(256);
        sb.append(
                "Нет задач для выполнения: проверьте конфиги метрик (enabled) и цели сбора (collect_target). ");
        sb.append("runId=").append(runId);
        sb.append(", infra=").append(infra);
        sb.append(", product_id=").append(productId);
        sb.append(", environment_id=").append(envId);
        sb.append(", metric_id=").append(metricId);
        sb.append(", container_id=").append(containerId);
        sb.append(", okd_id=").append(okdId);
        sb.append(", virtual_machine_id=").append(vmId);
        sb.append(", object_count=").append(objectIds.size());
        sb.append(", objects_considered=").append(plan.objectsConsidered());
        sb.append(", skipped_no_collect_target=").append(plan.skippedNoCollectTarget());
        sb.append(", skipped_no_enabled_metrics=").append(plan.skippedNoEnabledMetrics());
        if (objectIds.isEmpty()) {
            sb.append(
                    ". Подсказка: для выбранных product_id/environment_id не найдено ни одного объекта "
                            + "(или не заданы фильтры для группового сбора).");
        } else if (plan.objectsConsidered() > 0
                && plan.skippedNoCollectTarget() == plan.objectsConsidered()) {
            sb.append(
                    ". Подсказка: ни у одного объекта нет строки collect_target (или нет связи okd_pod для контейнера).");
        } else if (plan.skippedNoEnabledMetrics() > 0) {
            sb.append(
                    ". Подсказка: после init нет включённых Prometheus-метрик в *_collect_config — проверьте "
                            + "metric_catalog (infra_type/handler_type) и логи WARN про init.");
        }
        if (!objectIds.isEmpty()) {
            Integer oid0 = objectIds.get(0);
            sb.append(", first_object_id=").append(oid0);
            Integer ct0 =
                    oid0 != null
                            ? resolveCollectTargetId(infra, oid0, productId, envId, okdId)
                            : null;
            sb.append(", first_collect_target_id=").append(ct0);
        }
        return sb.toString();
    }

    private List<Integer> queryEnabledMetricIds(String table, String col, int objectId) {
        return jdbc.query(
                        "SELECT metric_id FROM "
                                + table
                                + " WHERE "
                                + col
                                + " = ? AND enabled IS TRUE ORDER BY metric_id",
                        (rs, i) -> (Integer) rs.getObject(1),
                        objectId)
                .stream()
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    private record Task(int collectTargetId, int metricId, String infra, int objectId) {}

    private record TaskPlan(
            List<Task> tasks,
            int objectsConsidered,
            int skippedNoCollectTarget,
            int skippedNoEnabledMetrics) {}

    /**
     * Best-effort resolved config + raw HTTP request/response for error table.
     */
    private Resolved resolveForError(MetricLoadRequest req) {
        ResolvedPrometheus rp = metricLoadService.resolvePrometheus(req);

        String base = appProperties.promUrl().replaceAll("/+$", "");
        String url =
                base
                        + "/api/v1/query_range?query="
                        + URLEncoder.encode(rp.query(), StandardCharsets.UTF_8)
                        + "&start="
                        + rp.from().getEpochSecond()
                        + "&end="
                        + rp.to().getEpochSecond()
                        + "&step="
                        + Math.max(1, rp.stepSec());
        try {
            // re-run raw query_range to capture response for error table (even if parsing failed in load()).
            var raw =
                    prometheusRangeQueryClient.queryRange(
                            rp.query(), rp.from().getEpochSecond(), rp.to().getEpochSecond(), rp.stepSec());
            return new Resolved(
                    rp.config() == null ? "" : rp.config().toString(),
                    "GET " + url,
                    raw.body() == null ? "" : raw.body(),
                    "");
        } catch (Exception ex) {
            return new Resolved(
                    rp.config() == null ? "" : rp.config().toString(),
                    "GET " + url,
                    "",
                    ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
        }
    }

    private record Resolved(String config, String request, String response, String message) {}
}


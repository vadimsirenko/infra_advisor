package com.infraadvisor.controller;

import com.infraadvisor.dto.CollectorRunDtos.CollectorRunRequest;
import com.infraadvisor.dto.CollectorRunDtos.CollectorRunResult;
import com.infraadvisor.dto.CollectorRunDtos.ScheduledCollectorRunRequest;
import com.infraadvisor.dto.CollectorRunDtos.ScheduledCollectorRunResult;
import com.infraadvisor.dto.ApiDtos.CollectorProbeRequest;
import com.infraadvisor.dto.ApiDtos.CollectorProbeResponse;
import com.infraadvisor.dto.ApiDtos.CollectorTasksResponse;
import com.infraadvisor.dto.ApiDtos.CollectorGroupsResponse;
import com.infraadvisor.dto.ApiDtos.CollectorUiResponse;
import com.infraadvisor.dto.ApiDtos.KeycloakPivotResponse;
import com.infraadvisor.dto.ApiDtos.KeycloakUsersSummaryResponse;
import com.infraadvisor.dto.ApiDtos.MetricProbeRow;
import com.infraadvisor.dto.ApiDtos.UiConfigResponse;
import com.infraadvisor.repository.CollectorRunLogRepository;
import com.infraadvisor.service.CollectorProbeService;
import com.infraadvisor.service.CollectorRunService;
import com.infraadvisor.service.CollectorScheduledRunService;
import com.infraadvisor.service.CollectorTasksService;
import com.infraadvisor.service.CollectorGroupsService;
import com.infraadvisor.service.KeycloakAnalyticsService;
import com.infraadvisor.dto.MetricLoadDtos.MetricLoadRequest;
import com.infraadvisor.dto.MetricLoadDtos.MetricLoadResult;
import com.infraadvisor.service.MetricLoadService;
import com.infraadvisor.service.MetricProbeReportService;
import com.infraadvisor.dto.OpsDtos;
import com.infraadvisor.dto.OpsDtos.*;
import com.infraadvisor.openapi.OpenApiDoc;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Sort.Direction;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@Tag(
        name = "Операции",
        description = "Keycloak, пробы коллекторов, загрузка метрик в БД, плановый сбор.")
public class OpsWebController {

    private final KeycloakAnalyticsService keycloakAnalyticsService;
    private final CollectorProbeService collectorProbeService;
    private final MetricProbeReportService metricProbeReportService;
    private final MetricLoadService metricLoadService;
    private final CollectorRunService collectorRunService;
    private final CollectorRunLogRepository collectorRunLogRepository;
    private final JdbcTemplate jdbcTemplate;
    private final CollectorTasksService collectorTasksService;
    private final CollectorScheduledRunService collectorScheduledRunService;
    private final CollectorGroupsService collectorGroupsService;

    @Operation(summary = "Keycloak: сводка активности пользователей (pivot)")
    @OpenApiDoc.Ok200
    @GetMapping("/keycloak/user-activity")
    public KeycloakPivotResponse kcPivot(
            @RequestParam(required = false) LocalDate fromDate,
            @RequestParam(required = false) LocalDate toDate,
            @RequestParam(defaultValue = "login") String metric,
            @RequestParam(required = false) String user,
            @RequestParam(required = false) Integer envId,
            @RequestParam(defaultValue = "false") boolean breakdown) {
        LocalDate to = toDate != null ? toDate : LocalDate.now();
        LocalDate from = fromDate != null ? fromDate : to.minusDays(29);
        return keycloakAnalyticsService.getPivot(from, to, metric, user, envId, breakdown);
    }

    @Operation(summary = "Keycloak: сводка уникальных пользователей за период")
    @OpenApiDoc.Ok200
    @GetMapping("/keycloak/users-summary")
    public KeycloakUsersSummaryResponse kcUsers(
            @RequestParam(required = false) LocalDate fromDate,
            @RequestParam(required = false) LocalDate toDate,
            @RequestParam(defaultValue = "login") String metric,
            @RequestParam(required = false) Integer envId) {
        LocalDate to = toDate != null ? toDate : LocalDate.now();
        LocalDate from = fromDate != null ? fromDate : to.minusDays(29);
        return keycloakAnalyticsService.usersSummary(from, to, metric, envId);
    }

    @Operation(summary = "Коллекторы: тестовый UI-конфиг для пробы")
    @OpenApiDoc.Ok200
    @GetMapping("/collector/test-ui")
    public CollectorUiResponse collectorUi() {
        return collectorProbeService.testUi();
    }

    @Operation(summary = "Коллекторы: выполнить пробный запрос")
    @OpenApiDoc.Mutate200
    @PostMapping("/collector/test-request")
    public CollectorProbeResponse collectorProbe(@RequestBody CollectorProbeRequest body) throws Exception {
        String collector = body != null ? body.collector() : null;
        String payload = body != null ? body.payload() : "";
        return collectorProbeService.runProbe(collector, payload);
    }

    @Operation(summary = "Отчёт по пробам метрик (Prometheus)")
    @OpenApiDoc.Ok200
    @GetMapping("/report/metric-probe")
    public List<MetricProbeRow> metricProbeReport(
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false, name = "infra_type") String infraType) {
        return metricProbeReportService.probeAll(limit, infraType);
    }

    @Operation(summary = "UI-конфиг (зарезервировано; делитель метрики — metric_catalog.metric_coeff)")
    @OpenApiDoc.Ok200
    @GetMapping("/ui-config")
    public UiConfigResponse uiConfig() {
        return new UiConfigResponse();
    }

    /**
     * Загрузка Prometheus-метрики за период: слияние {@code metric_catalog.default_request_template}
     * и {@code *_collect_config.request_data}, подстановка плейсхолдеров, {@code response_parse}, запись в {@code metrics}.
     */
    @Operation(
            operationId = "loadMetric",
            summary = "Загрузить одну Prometheus-метрику за период",
            description =
                    "Выполняет Prometheus query_range по слитому шаблону (каталог + collect_config), "
                            + "разбирает ответ по `response_parse` из шаблона и upsert-ит точки в таблицу `metrics`. "
                            + "Цель сбора: либо `collect_target_id`, либо `infra_type` вместе с `container_id`, "
                            + "`virtual_machine_id` или `okd_id` в зависимости от типа.")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Запрос к Prometheus выполнен; в теле — число записанных точек и предупреждения.",
                content =
                        @Content(
                                mediaType = "application/json",
                                schema = @Schema(implementation = MetricLoadResult.class))),
        @ApiResponse(responseCode = "400", description = "Некорректные параметры, несовпадение infra_type, ошибка HTTP/разбора Prometheus."),
        @ApiResponse(responseCode = "404", description = "Не найдены metric, collect_target или связанные сущности."),
        @ApiResponse(responseCode = "500", description = "Внутренняя ошибка сервера.")
    })
    @PostMapping({"/metric/load", "/metric/load/"})
    public MetricLoadResult loadMetric(@RequestBody MetricLoadRequest body) {
        return metricLoadService.load(body);
    }

    @Operation(summary = "История запусков коллектора")
    @OpenApiDoc.ListWithLimit
    @GetMapping("/collector/runs")
    public List<CollectorRunLogRow> collectorRuns(
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String dir) {
        if (limit < 1 || limit > 200) {
            throw new IllegalArgumentException("limit должен быть от 1 до 200");
        }

        Sort s = resolveCollectorRunsSort(sort, dir);
        return collectorRunLogRepository.findAll(PageRequest.of(0, limit, s)).stream()
                .map(OpsDtos::fromCollectorRun)
                .collect(Collectors.toList());
    }

    private static Sort resolveCollectorRunsSort(String sort, String dir) {
        String rawSort = sort == null ? "" : sort.trim().toLowerCase(Locale.ROOT);
        String rawDir = dir == null ? "" : dir.trim().toLowerCase(Locale.ROOT);
        Direction direction = "asc".equals(rawDir) ? Direction.ASC : Direction.DESC;

        Map<String, String> allowed =
                Map.of(
                        "started_at", "startedAt",
                        "status", "status",
                        "completed_at", "completedAt",
                        "service_metrics_count", "serviceMetricsCount",
                        "app_metrics_count", "appMetricsCount");

        String prop = allowed.get(rawSort);
        if (prop == null) {
            // Дефолт: последние запуски сверху.
            prop = allowed.get("started_at");
            direction = Direction.DESC;
        }
        return Sort.by(direction, prop);
    }

    @Operation(summary = "Очистка журнала collector_run_log (с предпросмотром)")
    @OpenApiDoc.Mutate200
    @PostMapping("/collector/runs/cleanup")
    public CollectorRunsCleanupResult collectorRunsCleanup(@RequestBody CollectorRunsCleanupRequest body) {
        if (body == null) {
            throw new IllegalArgumentException("Тело запроса обязательно");
        }
        if (body.startedBefore() == null) {
            throw new IllegalArgumentException("started_before обязателен (YYYY-MM-DD)");
        }

        LocalDate startedBefore = body.startedBefore();
        Instant startedBeforeTs = startedBefore.atStartOfDay().toInstant(ZoneOffset.UTC);

        List<String> rawStatuses = body.statuses() != null ? body.statuses() : List.of();
        if (rawStatuses.isEmpty()) {
            throw new IllegalArgumentException("statuses обязателен (минимум один статус)");
        }

        boolean forceDeleteRunning = Boolean.TRUE.equals(body.forceDeleteRunning());
        Set<String> allowedStatuses = Set.of("queued", "running", "success", "failed");
        List<String> statuses =
                rawStatuses.stream()
                        .filter(s -> s != null && !s.isBlank())
                        .map(s -> s.trim().toLowerCase(Locale.ROOT))
                        .filter(allowedStatuses::contains)
                        // По умолчанию running не удаляем, даже если пользователь его передал.
                        .filter(s -> forceDeleteRunning || !"running".equals(s))
                        .distinct()
                        .toList();
        if (statuses.isEmpty()) {
            throw new IllegalArgumentException("После фильтрации statuses не осталось допустимых значений");
        }

        boolean dryRun = Boolean.TRUE.equals(body.dryRun());
        if (!dryRun) {
            String confirm = body.confirmText() != null ? body.confirmText().trim() : "";
            if (!"DELETE".equals(confirm)) {
                throw new IllegalArgumentException("Для удаления нужно confirm_text=DELETE");
            }
        }

        String in = statuses.stream().map(s -> "?").collect(Collectors.joining(","));
        String where = "started_at < ? AND status IN (" + in + ")";
        Object[] args = new Object[1 + statuses.size()];
        args[0] = java.sql.Timestamp.from(startedBeforeTs);
        for (int i = 0; i < statuses.size(); i++) {
            args[i + 1] = statuses.get(i);
        }

        Integer toDelete =
                jdbcTemplate.queryForObject("SELECT count(*) FROM collector_run_log WHERE " + where, Integer.class, args);
        int n = toDelete != null ? toDelete : 0;
        if (dryRun) {
            return new CollectorRunsCleanupResult(n, 0);
        }

        int deleted = jdbcTemplate.update("DELETE FROM collector_run_log WHERE " + where, args);
        return new CollectorRunsCleanupResult(0, deleted);
    }

    @Operation(summary = "KPI журнала коллекторов за последние 24 часа")
    @OpenApiDoc.Ok200
    @GetMapping("/collector/runs/stats")
    public CollectorRunsStats collectorRunsStats() {
        Integer queued = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM collector_run_log WHERE status='queued'",
                Integer.class);
        Integer running = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM collector_run_log WHERE status='running'",
                Integer.class);

        Integer success24 =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM collector_run_log WHERE status='success' AND started_at >= NOW() - INTERVAL '24 hours'",
                        Integer.class);
        Integer failed24 =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM collector_run_log WHERE status='failed' AND started_at >= NOW() - INTERVAL '24 hours'",
                        Integer.class);

        Double avgDurSec =
                jdbcTemplate.queryForObject(
                        """
                        SELECT COALESCE(AVG(EXTRACT(EPOCH FROM (completed_at - started_at))), 0)
                        FROM collector_run_log
                        WHERE completed_at IS NOT NULL
                          AND started_at IS NOT NULL
                          AND started_at >= NOW() - INTERVAL '24 hours'
                        """,
                        Double.class);

        return new CollectorRunsStats(
                queued != null ? queued : 0,
                running != null ? running : 0,
                success24 != null ? success24 : 0,
                failed24 != null ? failed24 : 0,
                avgDurSec != null ? avgDurSec : 0.0);
    }

    @Operation(summary = "Ошибки воркера по конкретному прогону (collector_run_errors)")
    @OpenApiDoc.Ok200
    @GetMapping("/collector/runs/{id}/errors")
    public List<CollectorRunErrorRow> collectorRunErrors(@PathVariable("id") int id) {
        if (id <= 0) {
            throw new IllegalArgumentException("id должен быть > 0");
        }
        return jdbcTemplate.query(
                """
                SELECT id, run_id, metric_id, collect_target_id, message, created_at
                FROM collector_run_errors
                WHERE run_id = ?
                ORDER BY created_at DESC
                LIMIT 200
                """,
                (rs, i) ->
                        new CollectorRunErrorRow(
                                rs.getLong("id"),
                                rs.getInt("run_id"),
                                (Integer) rs.getObject("metric_id"),
                                (Integer) rs.getObject("collect_target_id"),
                                rs.getString("message"),
                                rs.getTimestamp("created_at").toInstant()),
                id);
    }

    @Operation(summary = "Запустить сбор метрик (коллекторный run)")
    @OpenApiDoc.Mutate200
    @PostMapping("/collector/run")
    public CollectorRunResult collectorRun(@RequestBody CollectorRunRequest body) {
        return collectorRunService.run(body);
    }

    @Operation(
            summary = "Плановый сборщик: список задач (что собирать)",
            description =
                    "Возвращает список задач для внешнего планировщика (OKD CronJob): какие Prometheus-метрики "
                            + "нужно собрать (metric_id) и куда их писать (collect_target_id). "
                            + "В список попадают только включённые конфиги (enabled=true) и только handler_type=prometheus.")
    @OpenApiDoc.Ok200
    @GetMapping("/collector/tasks")
    public CollectorTasksResponse collectorTasks() {
        return new CollectorTasksResponse(collectorTasksService.listPrometheusTasks());
    }

    @Operation(
            summary = "Плановый сборщик: список групп (для оптимизации запросов)",
            description =
                    "Возвращает группировку задач по принципу: (metric_id + scope). "
                            + "Для okd/okd_container scope=okd_id, для vm scope=product_environment_id. "
                            + "Нужно, чтобы сборщик мог собирать пачками: один PromQL на группу.")
    @OpenApiDoc.Ok200
    @GetMapping("/collector/groups")
    public CollectorGroupsResponse collectorGroups() {
        return new CollectorGroupsResponse(collectorGroupsService.listPrometheusGroups());
    }

    @Operation(
            summary = "Плановый сборщик: постановка групп в очередь (CronJob-friendly)",
            description =
                    "Формирует список групп (как GET /collector/groups) и создаёт по одной записи collector_run_log со status=queued на каждую группу. "
                    + "Сбор метрик выполняет фоновый CollectorRunWorker. Диапазон дней: days (до сегодня UTC) или from_date+to_date. "
                    + "dry_run=true — только число групп, без записей в БД.")
    @OpenApiDoc.Mutate200
    @PostMapping("/collector/run-scheduled")
    public ScheduledCollectorRunResult collectorRunScheduled(@RequestBody ScheduledCollectorRunRequest body) {
        return collectorScheduledRunService.runScheduled(body);
    }
}

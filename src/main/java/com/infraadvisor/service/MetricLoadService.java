package com.infraadvisor.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.domain.CollectTarget;
import com.infraadvisor.domain.MetricCatalog;
import com.infraadvisor.dto.MetricLoadDtos.MetricLoadRequest;
import com.infraadvisor.dto.MetricLoadDtos.MetricLoadResult;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.repository.CollectTargetRepository;
import com.infraadvisor.repository.MetricCatalogRepository;
import com.infraadvisor.service.discovery.OkdContainerDiscoveryService;
import com.infraadvisor.service.persistence.CollectConfigOverrideLoader;
import com.infraadvisor.service.persistence.MetricPointWriter;
import com.infraadvisor.service.prometheus.PrometheusRangeQueryClient;
import com.infraadvisor.service.prometheus.PrometheusRangeQueryClient.HttpResult;
import com.infraadvisor.service.prometheus.PrometheusResponseParser;
import com.infraadvisor.service.prometheus.PrometheusResponseParser.TsValue;
import com.infraadvisor.util.JsonMerge;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
@Slf4j
public class MetricLoadService {

    private static final String SPECIAL_FIND_CONTAINERS = "FIND_CONTAINERS";

    private final MetricCatalogRepository metricCatalogRepository;
    private final CollectTargetRepository collectTargetRepository;
    private final PrometheusRangeQueryClient prometheusRangeQueryClient;
    private final PrometheusResponseParser prometheusResponseParser;
    private final JdbcTemplate jdbc;
    private final MetricPointWriter metricPointWriter;
    private final CollectConfigOverrideLoader collectConfigOverrideLoader;
    private final OkdContainerDiscoveryService okdContainerDiscoveryService;
    private final ObjectMapper objectMapper;
    private final com.infraadvisor.config.AppProperties appProperties;
    private final MeterRegistry meterRegistry;
    /** Только запись в БД; HTTP к Prometheus выполняется вне транзакции (см. {@link #load}). */
    private final TransactionTemplate writeTx;

    public MetricLoadResult load(MetricLoadRequest req) {
        Timer.Sample sample = Timer.start(meterRegistry);
        final String[] outcome = {"error"};
        long startedAt = System.nanoTime();
        try {
            ResolvedPrometheus rp = resolvePrometheus(req);

            HttpResult http;
            try {
                http =
                        prometheusRangeQueryClient.queryRange(
                                rp.query(), rp.from().getEpochSecond(), rp.to().getEpochSecond(), rp.stepSec());
            } catch (Exception ex) {
                outcome[0] = "http_error";
                throw new IllegalArgumentException("Ошибка HTTP Prometheus: " + ex.getMessage(), ex);
            }
            if (http.status() < 200 || http.status() >= 300) {
                outcome[0] = "http_" + http.status();
                throw new IllegalArgumentException("Prometheus HTTP " + http.status());
            }

            JsonNode responseParse = rp.config().path("response_parse");

            List<String> warnings = new ArrayList<>();
            if (responseParse == null || responseParse.isMissingNode() || !responseParse.isObject()) {
                warnings.add("В шаблоне нет response_parse — использованы значения по умолчанию парсера");
            }

            if (SPECIAL_FIND_CONTAINERS.equalsIgnoreCase(rp.metricCode())
                    && "okd".equalsIgnoreCase(rp.collectTarget().getInfraType())) {
                int touched =
                        writeTx.execute(
                                status ->
                                        okdContainerDiscoveryService.discoverFromPrometheusResponse(
                                                rp.collectTarget().getOkdId(), http.body()));
                long ms = (System.nanoTime() - startedAt) / 1_000_000;
                log.info(
                        "metric load (discovery) done in {} ms (metricId={}, code={}, collectTargetId={}, okdId={}, httpStatus={}, touched={})",
                        ms,
                        rp.metricId(),
                        rp.metricCode(),
                        rp.collectTarget().getId(),
                        rp.collectTarget().getOkdId(),
                        http.status(),
                        touched);
                outcome[0] = "discovery";
                return new MetricLoadResult(touched, http.status(), rp.collectTarget().getId(), rp.metricId(), warnings);
            }

            List<TsValue> points;
            try {
                points = prometheusResponseParser.parse(http.body(), responseParse);
            } catch (Exception ex) {
                outcome[0] = "parse_error";
                throw new IllegalArgumentException("Разбор ответа: " + ex.getMessage(), ex);
            }

            int written =
                    writeTx.execute(
                            status ->
                                    metricPointWriter.upsertMetrics(
                                            rp.collectTarget().getId(), rp.metricId(), points));
            long ms = (System.nanoTime() - startedAt) / 1_000_000;
            log.info(
                    "metric load done in {} ms (metricId={}, code={}, collectTargetId={}, httpStatus={}, points={}, written={})",
                    ms,
                    rp.metricId(),
                    rp.metricCode(),
                    rp.collectTarget().getId(),
                    http.status(),
                    points.size(),
                    written);
            outcome[0] = "success";
            return new MetricLoadResult(written, http.status(), rp.collectTarget().getId(), rp.metricId(), warnings);
        } finally {
            sample.stop(
                    Timer.builder("infraadvisor.metric.load")
                            .tag("outcome", outcome[0])
                            .register(meterRegistry));
        }
    }

    /**
     * Разрешает и возвращает Prometheus-конфиг (query/response_parse) с подстановками плейсхолдеров
     * без выполнения HTTP и без записи в БД. Используется очередью коллекторов для логирования ошибок.
     */
    public ResolvedPrometheus resolvePrometheus(MetricLoadRequest req) {
        if (req.metricId() == null) {
            throw new IllegalArgumentException("metric_id обязателен");
        }
        if (req.fromTs() == null || req.fromTs().isBlank() || req.toTs() == null || req.toTs().isBlank()) {
            throw new IllegalArgumentException("from_ts и to_ts обязательны");
        }
        int step = req.stepSec() == null ? 60 : Math.max(1, Math.min(req.stepSec(), 86400));

        MetricCatalog catalog =
                metricCatalogRepository.findById(req.metricId()).orElseThrow(() -> new NotFoundException("metric"));
        if (!"prometheus".equalsIgnoreCase(catalog.getHandlerType())) {
            throw new IllegalArgumentException(
                    "Загрузка реализована только для handler_type=prometheus, сейчас: " + catalog.getHandlerType());
        }
        CollectTarget target = resolveTarget(req);
        String metricCode = catalog.getCode() == null ? "" : catalog.getCode().trim();
        if (!catalog.getInfraType().equalsIgnoreCase(target.getInfraType())) {
            throw new IllegalArgumentException(
                    "infra_type метрики ("
                            + catalog.getInfraType()
                            + ") не совпадает с collect_target ("
                            + target.getInfraType()
                            + ")");
        }

        JsonNode catalogTpl = catalog.getDefaultRequestTemplate();
        JsonNode override = collectConfigOverrideLoader.loadCollectOverride(req.metricId(), target);
        JsonNode base = catalogTpl == null ? objectMapper.createObjectNode() : catalogTpl.deepCopy();
        JsonNode merged = JsonMerge.deepMerge(base, override);
        Map<String, String> vars = buildTemplateVars(target);
        merged = JsonMerge.replaceInJsonStrings(merged, vars);

        String query = merged.path("query").asText("").trim();
        if (query.isEmpty()) {
            throw new IllegalArgumentException("После слияния шаблонов поле query пустое");
        }

        Instant from = parseInstant(req.fromTs(), "from_ts");
        Instant to = parseInstant(req.toTs(), "to_ts");
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("to_ts должен быть >= from_ts");
        }
        return new ResolvedPrometheus(req.metricId(), metricCode, target, merged, query, from, to, step);
    }

    public record ResolvedPrometheus(
            int metricId,
            String metricCode,
            CollectTarget collectTarget,
            JsonNode config,
            String query,
            Instant from,
            Instant to,
            int stepSec) {}

    private CollectTarget resolveTarget(MetricLoadRequest req) {
        if (req.collectTargetId() != null) {
            return collectTargetRepository
                    .findById(req.collectTargetId())
                    .orElseThrow(() -> new NotFoundException("collect_target"));
        }
        if (req.infraType() == null || req.infraType().isBlank()) {
            throw new IllegalArgumentException("Укажите collect_target_id либо infra_type и id объекта");
        }
        String it = req.infraType().trim().toLowerCase();
        return switch (it) {
            case "docker" -> {
                if (req.containerId() == null) {
                    throw new IllegalArgumentException("Для infra_type=docker нужен container_id");
                }
                yield collectTargetRepository
                        .findByContainerIdAndInfraType(req.containerId(), "docker")
                        .orElseThrow(() -> new NotFoundException("collect_target"));
            }
            case "okd_container" -> {
                if (req.containerId() == null) {
                    throw new IllegalArgumentException("Для infra_type=okd_container нужен container_id");
                }
                if (req.okdId() == null) {
                    throw new IllegalArgumentException("Для infra_type=okd_container нужен okd_id (контекст контура)");
                }
                yield collectTargetRepository
                        .findByContainerIdAndOkdIdAndInfraType(req.containerId(), req.okdId(), "okd_container")
                        .orElseThrow(() -> new NotFoundException("collect_target"));
            }
            case "vm" -> {
                if (req.virtualMachineId() == null) {
                    throw new IllegalArgumentException("Для infra_type=vm нужен virtual_machine_id");
                }
                yield collectTargetRepository
                        .findByVirtualMachineIdAndInfraType(req.virtualMachineId(), "vm")
                        .orElseThrow(() -> new NotFoundException("collect_target"));
            }
            case "okd" -> {
                if (req.okdId() == null) {
                    throw new IllegalArgumentException("Для infra_type=okd нужен okd_id");
                }
                yield collectTargetRepository
                        .findByOkdIdAndInfraType(req.okdId(), "okd")
                        .orElseThrow(() -> new NotFoundException("collect_target"));
            }
            default -> throw new IllegalArgumentException("Неподдерживаемый infra_type для загрузки: " + it);
        };
    }

    private Map<String, String> buildTemplateVars(CollectTarget t) {
        Map<String, String> m = new LinkedHashMap<>();
        if (t.getContainerId() != null) {
            List<ContainerCtxRow> rows =
                    jdbc.query(
                            """
                            SELECT c.code AS container_code,
                                   COALESCE(
                                     (SELECT o.namespace FROM okd_pod op
                                      JOIN okd o ON o.id = op.okd_id
                                      WHERE op.container_id = c.id
                                      ORDER BY o.id LIMIT 1), '') AS namespace
                            FROM container c WHERE c.id = ?
                            """,
                            (rs, i) ->
                                    new ContainerCtxRow(
                                            rs.getString("container_code"),
                                            rs.getString("namespace") == null ? "" : rs.getString("namespace")),
                            t.getContainerId());
            if (!rows.isEmpty()) {
                ContainerCtxRow row = rows.get(0);
                String code = row.containerCode() == null ? "" : row.containerCode();
                String ns = row.namespace() == null ? "" : row.namespace();
                m.put("container", code);
                m.put("container_code", code);
                m.put("namespace", ns);
            }
        }
        if (t.getVirtualMachineId() != null) {
            List<VmIpRow> rows =
                    jdbc.query(
                            "SELECT COALESCE(NULLIF(TRIM(ip),''), NULLIF(TRIM(host_name),''), '') AS server_ip FROM virtual_machine WHERE id = ?",
                            (rs, i) ->
                                    new VmIpRow(rs.getString("server_ip") == null ? "" : rs.getString("server_ip")),
                            t.getVirtualMachineId());
            if (!rows.isEmpty()) {
                String host = rows.get(0).serverIp() == null ? "" : rows.get(0).serverIp();
                Integer portObj = appProperties == null ? null : appProperties.nodeExporterPort();
                int port = portObj != null && portObj > 0 ? portObj : 9100;

                m.put("server_ip", host);
                // совместимость: в шаблонах VM часто используют {hostname}
                m.put("hostname", host);
                // требование: {hostname}:{node-exporter-port} для instance
                m.put("node-exporter-port", String.valueOf(port));
                m.put("node_exporter_port", String.valueOf(port));
                m.put("instance", host.isBlank() ? "" : (host + ":" + port));
            }
        }
        if (t.getOkdId() != null) {
            List<OkdNsRow> rows =
                    jdbc.query(
                            "SELECT namespace FROM okd WHERE id = ?",
                            (rs, i) ->
                                    new OkdNsRow(rs.getString("namespace") == null ? "" : rs.getString("namespace")),
                            t.getOkdId());
            if (!rows.isEmpty()) {
                m.put("namespace", rows.get(0).namespace() == null ? "" : rows.get(0).namespace());
            }
        }
        m.put("realm", "");
        return m;
    }

    /** Контекст контейнера для подстановки в шаблоны Prometheus. */
    private record ContainerCtxRow(String containerCode, String namespace) {}

    private record VmIpRow(String serverIp) {}

    private record OkdNsRow(String namespace) {}

    private static Instant parseInstant(String raw, String field) {
        String s = raw.trim();
        try {
            return Instant.parse(s);
        } catch (DateTimeParseException ignored) {
        }
        try {
            return OffsetDateTime.parse(s).toInstant();
        } catch (DateTimeParseException ignored) {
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

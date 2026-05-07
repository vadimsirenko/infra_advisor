package com.infraadvisor.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.domain.MetricCatalog;
import com.infraadvisor.dto.InfraDtos.MetricStatusRow;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.repository.MetricCatalogRepository;
import com.infraadvisor.util.DbJsonb;
import jakarta.annotation.PostConstruct;
import java.util.Arrays;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class OkdVmMetricCollectService {

    /**
     * Логгер вне пакета {@code com.infraadvisor}: его не отключает {@code APP_LOG_LEVEL} /
     * {@code logging.level.com.infraadvisor}. Ищите в логах по имени {@code infra.jdbc.collect} или по префиксу
     * {@code INSERT collect_target} / {@code INSERT virtual_machine_collect_config}.
     */
    private static final Logger JDBC_SQL_AUDIT = LoggerFactory.getLogger("infra.jdbc.collect");

    /** Как в сид-данных fill_data: явный интервал планового сбора (сек). */
    private static final int DEFAULT_COLLECT_INTERVAL_SEC = 3600;

    private static final String METRICS_OKD_SQL =
            """
            SELECT
                mc.id          AS metric_id,
                mc.code        AS metric_code,
                mc.name        AS metric_name,
                mc.unit        AS metric_unit,
                mc.infra_type  AS infra_type,
                cc.id          AS config_id,
                cc.enabled     AS enabled,
                cc.handler_type AS handler_type,
                cc.request_data AS request_data,
                cc.interval_sec AS interval_sec
            FROM metric_catalog mc
            LEFT JOIN okd_collect_config cc
                   ON cc.metric_id = mc.id AND cc.okd_id = ?
            WHERE (? IS NULL OR mc.infra_type = ?)
              AND EXISTS (
                SELECT 1
                FROM metric_catalog_tag mct
                JOIN okd_tag ot ON ot.tag_id = mct.tag_id
                WHERE mct.metric_id = mc.id AND ot.okd_id = ?
              )
            ORDER BY mc.name
            """;

    private static final String METRICS_VM_SQL =
            """
            SELECT
                mc.id          AS metric_id,
                mc.code        AS metric_code,
                mc.name        AS metric_name,
                mc.unit        AS metric_unit,
                mc.infra_type  AS infra_type,
                cc.id          AS config_id,
                cc.enabled     AS enabled,
                cc.handler_type AS handler_type,
                cc.request_data AS request_data,
                cc.interval_sec AS interval_sec
            FROM metric_catalog mc
            LEFT JOIN virtual_machine_collect_config cc
                   ON cc.metric_id = mc.id AND cc.virtual_machine_id = ?
            WHERE (? IS NULL OR mc.infra_type = ?)
              AND EXISTS (
                SELECT 1
                FROM metric_catalog_tag mct
                JOIN virtual_machine_tag vt ON vt.tag_id = mct.tag_id
                WHERE mct.metric_id = mc.id AND vt.virtual_machine_id = ?
              )
            ORDER BY mc.name
            """;

    private final MetricCatalogRepository metricCatalogRepository;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public OkdVmMetricCollectService(
            MetricCatalogRepository metricCatalogRepository, JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.metricCatalogRepository = metricCatalogRepository;
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    void logJdbcAuditLoggerActive() {
        JDBC_SQL_AUDIT.info(
                "infra.jdbc.collect: enabled — JDBC INSERT collect_target / *_collect_config are logged here (not in Hibernate SQL)");
    }

    /**
     * Цель сбора для кластера OKD (аналогично ВМ): нужна для metrics и планировщика.
     *
     * @return id {@code collect_target} или {@code null}
     */
    public Integer resolveOrInsertOkdCollectTarget(int okdId) {
        Integer existing =
                jdbc.query(
                                "SELECT id FROM collect_target WHERE infra_type='okd' AND okd_id=? LIMIT 1",
                                (rs, i) -> (Integer) rs.getObject(1),
                                okdId)
                        .stream()
                        .findFirst()
                        .orElse(null);
        if (existing != null) {
            JDBC_SQL_AUDIT.info(
                    "SKIP INSERT collect_target (okd): okd_id={} existing_collect_target_id={} (no new INSERT)",
                    okdId,
                    existing);
            return existing;
        }
        String insertCollectTargetOkd =
                """
                INSERT INTO collect_target (infra_type, okd_id)
                SELECT 'okd', ?
                WHERE NOT EXISTS (
                  SELECT 1 FROM collect_target WHERE infra_type = 'okd' AND okd_id = ?
                )
                """;
        logJdbcInsert("INSERT collect_target (okd okd_id=" + okdId + ")", insertCollectTargetOkd, okdId, okdId);
        jdbc.update(insertCollectTargetOkd, okdId, okdId);
        return jdbc.query(
                                "SELECT id FROM collect_target WHERE infra_type='okd' AND okd_id=? LIMIT 1",
                                (rs, i) -> (Integer) rs.getObject(1),
                                okdId)
                        .stream()
                        .findFirst()
                        .orElse(null);
    }

    @Transactional
    public void initForOkd(int okdId) {
        verifyOkd(okdId);
        resolveOrInsertOkdCollectTarget(okdId);
        // Один запрос из metric_catalog: не зависит от JPA-сессии и совпадает с логикой импорта/инициализации.
        String insertOkdConfigs =
                """
                INSERT INTO okd_collect_config (okd_id, metric_id, handler_type, request_data, interval_sec, enabled)
                SELECT ?, mc.id, mc.handler_type, NULL::jsonb, ?, true
                FROM metric_catalog mc
                WHERE mc.infra_type = 'okd'
                  AND mc.handler_type = 'prometheus'
                  AND EXISTS (
                    SELECT 1
                    FROM metric_catalog_tag mct
                    JOIN okd_tag ot ON ot.tag_id = mct.tag_id
                    WHERE mct.metric_id = mc.id AND ot.okd_id = ?
                  )
                ON CONFLICT ON CONSTRAINT okd_collect_config_okd_metric_key
                DO NOTHING
                """;
        logJdbcInsert(
                "INSERT okd_collect_config (batch okd_id=" + okdId + ")",
                insertOkdConfigs,
                okdId,
                DEFAULT_COLLECT_INTERVAL_SEC,
                okdId);
        int inserted = jdbc.update(insertOkdConfigs, okdId, DEFAULT_COLLECT_INTERVAL_SEC, okdId);
        log.info("Метрики OKD id={}: okd_collect_config затронуто строк (INSERT … DO NOTHING): {}", okdId, inserted);
    }

    /**
     * Строка {@code collect_target} для ВМ нужна воркеру сбора и записи metrics; без неё задачи не
     * строятся (например ВМ только что создана импортом CSV). Вызывать только для существующей ВМ.
     *
     * @return id цели сбора или {@code null}, если вставить не удалось
     */
    public Integer resolveOrInsertVmCollectTarget(int virtualMachineId) {
        Integer existing =
                jdbc.query(
                                "SELECT id FROM collect_target WHERE infra_type='vm' AND virtual_machine_id=? LIMIT 1",
                                (rs, i) -> (Integer) rs.getObject(1),
                                virtualMachineId)
                        .stream()
                        .findFirst()
                        .orElse(null);
        if (existing != null) {
            JDBC_SQL_AUDIT.info(
                    "SKIP INSERT collect_target (vm): virtual_machine_id={} existing_collect_target_id={} (no new INSERT)",
                    virtualMachineId,
                    existing);
            return existing;
        }
        String insertCollectTargetVm =
                """
                INSERT INTO collect_target (infra_type, virtual_machine_id)
                SELECT 'vm', ?
                WHERE NOT EXISTS (
                  SELECT 1 FROM collect_target WHERE infra_type = 'vm' AND virtual_machine_id = ?
                )
                """;
        logJdbcInsert(
                "INSERT collect_target (vm virtual_machine_id=" + virtualMachineId + ")",
                insertCollectTargetVm,
                virtualMachineId,
                virtualMachineId);
        jdbc.update(insertCollectTargetVm, virtualMachineId, virtualMachineId);
        return jdbc.query(
                                "SELECT id FROM collect_target WHERE infra_type='vm' AND virtual_machine_id=? LIMIT 1",
                                (rs, i) -> (Integer) rs.getObject(1),
                                virtualMachineId)
                        .stream()
                        .findFirst()
                        .orElse(null);
    }

    @Transactional
    public void initForVirtualMachine(int virtualMachineId) {
        verifyVm(virtualMachineId);
        resolveOrInsertVmCollectTarget(virtualMachineId);
        String insertVmConfigs =
                """
                INSERT INTO virtual_machine_collect_config
                  (virtual_machine_id, metric_id, handler_type, request_data, interval_sec, enabled)
                SELECT ?, mc.id, mc.handler_type, NULL::jsonb, ?, true
                FROM metric_catalog mc
                WHERE mc.infra_type = 'vm'
                  AND mc.handler_type = 'prometheus'
                  AND EXISTS (
                    SELECT 1
                    FROM metric_catalog_tag mct
                    JOIN virtual_machine_tag vt ON vt.tag_id = mct.tag_id
                    WHERE mct.metric_id = mc.id AND vt.virtual_machine_id = ?
                  )
                ON CONFLICT ON CONSTRAINT vm_collect_config_vm_metric_key
                DO NOTHING
                """;
        logJdbcInsert(
                "INSERT virtual_machine_collect_config (batch virtual_machine_id=" + virtualMachineId + ")",
                insertVmConfigs,
                virtualMachineId,
                DEFAULT_COLLECT_INTERVAL_SEC,
                virtualMachineId);
        int inserted = jdbc.update(insertVmConfigs, virtualMachineId, DEFAULT_COLLECT_INTERVAL_SEC, virtualMachineId);
        log.info(
                "Метрики VM id={}: virtual_machine_collect_config затронуто строк (INSERT … DO NOTHING): {}",
                virtualMachineId,
                inserted);
    }

    public List<MetricStatusRow> metricsForOkd(int okdId, String catalogInfraType) {
        verifyOkd(okdId);
        String filter =
                InfraMapping.resolveCatalogInfraType(
                        catalogInfraType, null, false, InfraMapping.MetricCatalogTarget.OKD_CLUSTER);
        return jdbc.query(
                METRICS_OKD_SQL,
                (rs, i) ->
                        new MetricStatusRow(
                                rs.getInt("metric_id"),
                                rs.getString("metric_code"),
                                rs.getString("metric_name"),
                                rs.getString("metric_unit"),
                                rs.getString("infra_type"),
                                (Integer) rs.getObject("config_id"),
                                (Boolean) rs.getObject("enabled"),
                                rs.getString("handler_type"),
                                DbJsonb.toJava(objectMapper, rs.getObject("request_data")),
                                (Integer) rs.getObject("interval_sec")),
                okdId,
                filter,
                filter,
                okdId);
    }

    public List<MetricStatusRow> metricsForVirtualMachine(int virtualMachineId, String catalogInfraType) {
        verifyVm(virtualMachineId);
        String filter =
                InfraMapping.resolveCatalogInfraType(
                        catalogInfraType, null, false, InfraMapping.MetricCatalogTarget.VIRTUAL_MACHINE);
        return jdbc.query(
                METRICS_VM_SQL,
                (rs, i) ->
                        new MetricStatusRow(
                                rs.getInt("metric_id"),
                                rs.getString("metric_code"),
                                rs.getString("metric_name"),
                                rs.getString("metric_unit"),
                                rs.getString("infra_type"),
                                (Integer) rs.getObject("config_id"),
                                (Boolean) rs.getObject("enabled"),
                                rs.getString("handler_type"),
                                DbJsonb.toJava(objectMapper, rs.getObject("request_data")),
                                (Integer) rs.getObject("interval_sec")),
                virtualMachineId,
                filter,
                filter,
                virtualMachineId);
    }

    @Transactional
    public void toggleOkdMetric(int okdId, int metricId, boolean enabled) {
        verifyOkd(okdId);
        MetricCatalog mc =
                metricCatalogRepository.findById(metricId).orElseThrow(() -> new NotFoundException("metric"));
        String handler =
                mc.getHandlerType() != null && !mc.getHandlerType().isBlank()
                        ? mc.getHandlerType()
                        : InfraMapping.handlerForInfra(mc.getInfraType());
        jdbc.update(
                """
                INSERT INTO okd_collect_config (okd_id, metric_id, handler_type, request_data, interval_sec, enabled)
                VALUES (?, ?, ?, NULL::jsonb, NULL, ?)
                ON CONFLICT ON CONSTRAINT okd_collect_config_okd_metric_key
                DO UPDATE SET enabled = EXCLUDED.enabled
                """,
                okdId,
                metricId,
                handler,
                enabled);
    }

    @Transactional
    public void toggleVirtualMachineMetric(int virtualMachineId, int metricId, boolean enabled) {
        verifyVm(virtualMachineId);
        MetricCatalog mc =
                metricCatalogRepository.findById(metricId).orElseThrow(() -> new NotFoundException("metric"));
        String handler =
                mc.getHandlerType() != null && !mc.getHandlerType().isBlank()
                        ? mc.getHandlerType()
                        : InfraMapping.handlerForInfra(mc.getInfraType());
        jdbc.update(
                """
                INSERT INTO virtual_machine_collect_config
                  (virtual_machine_id, metric_id, handler_type, request_data, interval_sec, enabled)
                VALUES (?, ?, ?, NULL::jsonb, NULL, ?)
                ON CONFLICT ON CONSTRAINT vm_collect_config_vm_metric_key
                DO UPDATE SET enabled = EXCLUDED.enabled
                """,
                virtualMachineId,
                metricId,
                handler,
                enabled);
    }

    private void verifyOkd(int okdId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM okd WHERE id = ?", Integer.class, okdId);
        if (n == null || n == 0) {
            throw new NotFoundException("okd");
        }
    }

    private void verifyVm(int vmId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM virtual_machine WHERE id = ?", Integer.class, vmId);
        if (n == null || n == 0) {
            throw new NotFoundException("virtual_machine");
        }
    }

    /**
     * Текст SQL и параметры — в логгер {@link #JDBC_SQL_AUDIT} (имя {@code infra.jdbc.collect}), чтобы не теряться
     * при глушении пакета {@code com.infraadvisor}.
     */
    private static void logJdbcInsert(String headline, String sql, Object... params) {
        JDBC_SQL_AUDIT.info("{} | {} | params={}", headline, compactSql(sql), Arrays.toString(params));
    }

    /** Одна строка без лишних переводов строк — удобно читать в Docker / консоли. */
    private static String compactSql(String sql) {
        return sql.replace('\n', ' ').replaceAll(" +", " ").trim();
    }
}

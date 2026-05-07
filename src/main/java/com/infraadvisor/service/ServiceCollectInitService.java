package com.infraadvisor.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.domain.MetricCatalog;
import com.infraadvisor.dto.InfraDtos.MetricStatusRow;
import com.infraadvisor.repository.MetricCatalogRepository;
import com.infraadvisor.repository.MetricCollectConfigRepository;
import com.infraadvisor.util.DbJsonb;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ServiceCollectInitService {

    private final MetricCatalogRepository metricCatalogRepository;
    private final MetricCollectConfigRepository metricCollectConfigRepository;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public ServiceCollectInitService(
            MetricCatalogRepository metricCatalogRepository,
            MetricCollectConfigRepository metricCollectConfigRepository,
            JdbcTemplate jdbc,
            ObjectMapper objectMapper) {
        this.metricCatalogRepository = metricCatalogRepository;
        this.metricCollectConfigRepository = metricCollectConfigRepository;
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void initForService(int serviceId) {
        String handler = "prometheus";
        boolean pod =
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM okd_pod WHERE container_id = ?)",
                                Boolean.class,
                                serviceId));
        String infra =
                InfraMapping.resolveCatalogInfraType(null, serviceId, pod, InfraMapping.MetricCatalogTarget.SERVICE);
        // One round-trip вместо N*SELECT + N*INSERT (кнопка "обновить" в UI)
        jdbc.update(
                """
                INSERT INTO container_collect_config
                  (metric_id, container_id, handler_type, request_data, interval_sec, enabled)
                SELECT
                  mc.id,
                  ?,
                  mc.handler_type,
                  NULL::jsonb,
                  NULL,
                  TRUE
                FROM metric_catalog mc
                WHERE mc.handler_type = ?
                  AND mc.infra_type = ?
                  AND EXISTS (
                    SELECT 1
                    FROM metric_catalog_tag mct
                    JOIN container_tag ct ON ct.tag_id = mct.tag_id
                    WHERE mct.metric_id = mc.id AND ct.container_id = ?
                  )
                  AND NOT EXISTS (
                    SELECT 1
                    FROM container_collect_config x
                    WHERE x.container_id = ? AND x.metric_id = mc.id
                  )
                """,
                serviceId,
                handler,
                infra,
                serviceId,
                serviceId);
    }

    public List<MetricStatusRow> metricsWithStatus(int serviceId, String infraType) {
        String sql =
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
                LEFT JOIN container_collect_config cc
                       ON cc.metric_id = mc.id AND cc.container_id = ?
                WHERE (? IS NULL OR mc.infra_type = ?)
                  AND EXISTS (
                    SELECT 1
                    FROM metric_catalog_tag mct
                    JOIN container_tag ct ON ct.tag_id = mct.tag_id
                    WHERE mct.metric_id = mc.id AND ct.container_id = ?
                  )
                ORDER BY mc.name
                """;
        boolean pod =
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM okd_pod WHERE container_id = ?)",
                                Boolean.class,
                                serviceId));
        String filter =
                InfraMapping.resolveCatalogInfraType(
                        infraType, serviceId, pod, InfraMapping.MetricCatalogTarget.SERVICE);
        return jdbc.query(
                sql,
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
                serviceId,
                filter,
                filter,
                serviceId);
    }
}

package com.infraadvisor.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.domain.ProductEnvMetricConfig;
import com.infraadvisor.dto.InfraDtos.PecMetricStatusRow;
import com.infraadvisor.repository.ProductEnvMetricConfigRepository;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.util.DbJsonb;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductEnvMetricService {

    private static final String METRICS_WITH_STATUS =
            """
            SELECT
                mc.id          AS metric_id,
                mc.code        AS metric_code,
                mc.name        AS metric_name,
                mc.unit        AS metric_unit,
                mc.default_request_template AS default_request_template,
                pemc.id        AS config_id,
                pemc.enabled   AS enabled,
                pemc.request_data AS request_data
            FROM metric_catalog mc
            LEFT JOIN product_env_metric_config pemc
                   ON pemc.metric_id = mc.id AND pemc.product_environment_id = ?
            WHERE mc.infra_type = 'keycloak'
            ORDER BY mc.name
            """;

    private final JdbcTemplate jdbc;
    private final ProductEnvMetricConfigRepository productEnvMetricConfigRepository;
    private final ObjectMapper objectMapper;

    public ProductEnvMetricService(
            JdbcTemplate jdbc,
            ProductEnvMetricConfigRepository productEnvMetricConfigRepository,
            ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.productEnvMetricConfigRepository = productEnvMetricConfigRepository;
        this.objectMapper = objectMapper;
    }

    public List<PecMetricStatusRow> metricsWithStatus(int pecId) {
        return jdbc.query(
                METRICS_WITH_STATUS,
                (rs, i) ->
                        new PecMetricStatusRow(
                                rs.getInt("metric_id"),
                                rs.getString("metric_code"),
                                rs.getString("metric_name"),
                                rs.getString("metric_unit"),
                                DbJsonb.toJava(objectMapper, rs.getObject("default_request_template")),
                                (Integer) rs.getObject("config_id"),
                                (Boolean) rs.getObject("enabled"),
                                DbJsonb.toJava(objectMapper, rs.getObject("request_data"))),
                pecId);
    }

    @Transactional
    public ProductEnvMetricConfig toggle(int pecId, int metricId, boolean enabled) {
        ProductEnvMetricConfig row =
                productEnvMetricConfigRepository
                        .findByProductEnvironmentIdAndMetricId(pecId, metricId)
                        .orElseGet(
                                () -> {
                                    ProductEnvMetricConfig n = new ProductEnvMetricConfig();
                                    n.setProductEnvironmentId(pecId);
                                    n.setMetricId(metricId);
                                    return n;
                                });
        row.setEnabled(enabled);
        return productEnvMetricConfigRepository.save(row);
    }

    @Transactional
    public ProductEnvMetricConfig saveTemplate(int pecId, int metricId, boolean enabled, JsonNode requestData) {
        ProductEnvMetricConfig row =
                productEnvMetricConfigRepository
                        .findByProductEnvironmentIdAndMetricId(pecId, metricId)
                        .orElseGet(
                                () -> {
                                    ProductEnvMetricConfig n = new ProductEnvMetricConfig();
                                    n.setProductEnvironmentId(pecId);
                                    n.setMetricId(metricId);
                                    return n;
                                });
        row.setEnabled(enabled);
        row.setRequestData(requestData);
        return productEnvMetricConfigRepository.save(row);
    }

    @Transactional
    public ProductEnvMetricConfig resetTemplate(int pecId, int metricId) {
        ProductEnvMetricConfig row =
                productEnvMetricConfigRepository
                        .findByProductEnvironmentIdAndMetricId(pecId, metricId)
                        .orElseThrow(() -> new NotFoundException("product_env_metric_config not found"));
        row.setRequestData(null);
        return productEnvMetricConfigRepository.save(row);
    }
}

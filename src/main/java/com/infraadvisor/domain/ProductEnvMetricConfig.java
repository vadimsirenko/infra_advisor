package com.infraadvisor.domain;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(
        name = "product_env_metric_config",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "product_env_metric_config_product_environment_id_metric_id_key",
                        columnNames = {"product_environment_id", "metric_id"}))
public class ProductEnvMetricConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "product_environment_id", nullable = false)
    private Integer productEnvironmentId;

    @Column(name = "metric_id", nullable = false)
    private Integer metricId;

    @Column(nullable = false)
    private Boolean enabled = true;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "request_data", columnDefinition = "jsonb")
    private JsonNode requestData;

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public Integer getProductEnvironmentId() {
        return productEnvironmentId;
    }

    public void setProductEnvironmentId(Integer productEnvironmentId) {
        this.productEnvironmentId = productEnvironmentId;
    }

    public Integer getMetricId() {
        return metricId;
    }

    public void setMetricId(Integer metricId) {
        this.metricId = metricId;
    }

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }

    public JsonNode getRequestData() {
        return requestData;
    }

    public void setRequestData(JsonNode requestData) {
        this.requestData = requestData;
    }
}

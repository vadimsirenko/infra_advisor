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
        name = "metric_catalog",
        uniqueConstraints =
                @UniqueConstraint(name = "uq_metric_catalog_code_infra", columnNames = {"code", "infra_type"}))
public class MetricCatalog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false)
    private String code;

    @Column(nullable = false)
    private String name;

    @Column(columnDefinition = "text")
    private String description;

    private String unit;

    @Column(name = "infra_type", nullable = false)
    private String infraType;

    @Column(nullable = false)
    private String aggregation = "max";

    @Column(name = "handler_type", nullable = false)
    private String handlerType = "prometheus";

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "default_request_template", columnDefinition = "jsonb")
    private JsonNode defaultRequestTemplate;

    /**
     * Делитель сырого значения метрики при агрегации в контекст формул и в UI (целое ≥ 1).
     * Значение берётся только из каталога (например для байтов RAM может быть 1024², если так задано в БД). По умолчанию 1.
     */
    @Column(name = "metric_coeff", nullable = false)
    private Integer metricCoeff = 1;

    /**
     * Подпись группы на карточке ресурса: метрики с одинаковым значением попадают на один график.
     * {@code null} или пусто — в API и UI используется {@link #name}.
     */
    @Column(name = "chart_label")
    private String chartLabel;

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getUnit() {
        return unit;
    }

    public void setUnit(String unit) {
        this.unit = unit;
    }

    public String getInfraType() {
        return infraType;
    }

    public void setInfraType(String infraType) {
        this.infraType = infraType;
    }

    public String getAggregation() {
        return aggregation;
    }

    public void setAggregation(String aggregation) {
        this.aggregation = aggregation;
    }

    public String getHandlerType() {
        return handlerType;
    }

    public void setHandlerType(String handlerType) {
        this.handlerType = handlerType;
    }

    public JsonNode getDefaultRequestTemplate() {
        return defaultRequestTemplate;
    }

    public void setDefaultRequestTemplate(JsonNode defaultRequestTemplate) {
        this.defaultRequestTemplate = defaultRequestTemplate;
    }

    public Integer getMetricCoeff() {
        return metricCoeff;
    }

    public void setMetricCoeff(Integer metricCoeff) {
        this.metricCoeff = metricCoeff;
    }

    public String getChartLabel() {
        return chartLabel;
    }

    public void setChartLabel(String chartLabel) {
        this.chartLabel = chartLabel;
    }
}

package com.infraadvisor.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.time.LocalDate;
import java.util.Objects;

@Embeddable
public class MetricPointId implements Serializable {

    @Column(name = "metric_date", nullable = false)
    private LocalDate metricDate;

    @Column(name = "collect_target_id", nullable = false)
    private Integer collectTargetId;

    @Column(name = "metric_id", nullable = false)
    private Integer metricId;

    public MetricPointId() {}

    public MetricPointId(LocalDate metricDate, Integer collectTargetId, Integer metricId) {
        this.metricDate = metricDate;
        this.collectTargetId = collectTargetId;
        this.metricId = metricId;
    }

    public LocalDate getMetricDate() {
        return metricDate;
    }

    public void setMetricDate(LocalDate metricDate) {
        this.metricDate = metricDate;
    }

    public Integer getCollectTargetId() {
        return collectTargetId;
    }

    public void setCollectTargetId(Integer collectTargetId) {
        this.collectTargetId = collectTargetId;
    }

    public Integer getMetricId() {
        return metricId;
    }

    public void setMetricId(Integer metricId) {
        this.metricId = metricId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        MetricPointId that = (MetricPointId) o;
        return Objects.equals(metricDate, that.metricDate)
                && Objects.equals(collectTargetId, that.collectTargetId)
                && Objects.equals(metricId, that.metricId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(metricDate, collectTargetId, metricId);
    }
}

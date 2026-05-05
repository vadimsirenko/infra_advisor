package com.infraadvisor.domain;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "metrics")
public class MetricPoint {

    @EmbeddedId
    @JsonUnwrapped
    private MetricPointId id;

    @Column(nullable = false)
    private Double value;

    /**
     * Время последнего обновления записи (upsert). Не участвует в уникальности точки.
     */
    @Column(name = "ts", nullable = false)
    private Instant ts;

    public MetricPointId getId() {
        return id;
    }

    public void setId(MetricPointId id) {
        this.id = id;
    }

    public Double getValue() {
        return value;
    }

    public void setValue(Double value) {
        this.value = value;
    }

    public Instant getTs() {
        return ts;
    }

    public void setTs(Instant ts) {
        this.ts = ts;
    }
}

package com.infraadvisor.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(
        name = "okd_pod",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_okd_pod_okd_container",
                        columnNames = {"okd_id", "container_id"}))
public class OkdPodEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "okd_id", nullable = false)
    @JsonIgnore
    private OkdEntity okd;

    @ManyToOne(optional = false, fetch = FetchType.EAGER)
    @JoinColumn(name = "container_id", nullable = false)
    private MonitoredService service;

    @Column(name = "replic_count", nullable = false)
    private int replicCount = 0;

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    @JsonIgnore
    public OkdEntity getOkd() {
        return okd;
    }

    @JsonIgnore
    public void setOkd(OkdEntity okd) {
        this.okd = okd;
    }

    public MonitoredService getService() {
        return service;
    }

    public void setService(MonitoredService service) {
        this.service = service;
    }

    public int getReplicCount() {
        return replicCount;
    }

    public void setReplicCount(int replicCount) {
        this.replicCount = replicCount;
    }
}

package com.infraadvisor.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Единая цель сбора метрик (контейнер / ВМ / OKD). Факты {@code metrics} ссылаются на {@code id}.
 */
@Entity
@Table(name = "collect_target")
public class CollectTarget {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "infra_type", nullable = false)
    private String infraType;

    @Column(name = "container_id")
    private Integer containerId;

    @Column(name = "virtual_machine_id")
    private Integer virtualMachineId;

    @Column(name = "okd_id")
    private Integer okdId;

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public String getInfraType() {
        return infraType;
    }

    public void setInfraType(String infraType) {
        this.infraType = infraType;
    }

    public Integer getContainerId() {
        return containerId;
    }

    public void setContainerId(Integer containerId) {
        this.containerId = containerId;
    }

    public Integer getVirtualMachineId() {
        return virtualMachineId;
    }

    public void setVirtualMachineId(Integer virtualMachineId) {
        this.virtualMachineId = virtualMachineId;
    }

    public Integer getOkdId() {
        return okdId;
    }

    public void setOkdId(Integer okdId) {
        this.okdId = okdId;
    }
}

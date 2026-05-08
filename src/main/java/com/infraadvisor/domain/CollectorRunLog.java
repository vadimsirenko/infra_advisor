package com.infraadvisor.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "collector_run_log")
public class CollectorRunLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "collector_type", nullable = false, length = 32)
    private String collectorType;

    /** Тип задания: metrics (сбор метрик) или analysis (пересчёт анализа). */
    @Column(name = "task_type", nullable = false, length = 16)
    private String taskType = "metrics";

    @Column(name = "trigger_source", nullable = false, length = 16)
    private String triggerSource = "cli";

    @Column(nullable = false)
    private Integer days;

    @Column(name = "date_slice_from", nullable = false)
    private LocalDate dateSliceFrom;

    @Column(name = "date_slice_to", nullable = false)
    private LocalDate dateSliceTo;

    @Column(name = "infra_type", length = 32)
    private String infraType;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    /** Когда воркер перевёл запись из {@code queued} в {@code running}; нужно для reclaim зависших run. */
    @Column(name = "claimed_at")
    private Instant claimedAt;

    @Column(name = "iteration_finished_at")
    private Instant iterationFinishedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(nullable = false, length = 16)
    private String status = "running";

    @Column(name = "service_metrics_count", nullable = false)
    private Integer serviceMetricsCount = 0;

    @Column(name = "app_metrics_count", nullable = false)
    private Integer appMetricsCount = 0;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @Column(name = "product_id")
    private Integer productId;

    @Column(name = "container_id")
    private Integer containerId;

    @Column(name = "environment_id")
    private Integer environmentId;

    @Column(name = "okd_id")
    private Integer okdId;

    @Column(name = "virtual_machine_id")
    private Integer virtualMachineId;

    @Column(name = "metric_id")
    private Integer metricId;

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public String getCollectorType() {
        return collectorType;
    }

    public void setCollectorType(String collectorType) {
        this.collectorType = collectorType;
    }

    public String getTaskType() {
        return taskType;
    }

    public void setTaskType(String taskType) {
        this.taskType = taskType;
    }

    public String getTriggerSource() {
        return triggerSource;
    }

    public void setTriggerSource(String triggerSource) {
        this.triggerSource = triggerSource;
    }

    public Integer getDays() {
        return days;
    }

    public void setDays(Integer days) {
        this.days = days;
    }

    public LocalDate getDateSliceFrom() {
        return dateSliceFrom;
    }

    public void setDateSliceFrom(LocalDate dateSliceFrom) {
        this.dateSliceFrom = dateSliceFrom;
    }

    public LocalDate getDateSliceTo() {
        return dateSliceTo;
    }

    public void setDateSliceTo(LocalDate dateSliceTo) {
        this.dateSliceTo = dateSliceTo;
    }

    public String getInfraType() {
        return infraType;
    }

    public void setInfraType(String infraType) {
        this.infraType = infraType;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getClaimedAt() {
        return claimedAt;
    }

    public void setClaimedAt(Instant claimedAt) {
        this.claimedAt = claimedAt;
    }

    public Instant getIterationFinishedAt() {
        return iterationFinishedAt;
    }

    public void setIterationFinishedAt(Instant iterationFinishedAt) {
        this.iterationFinishedAt = iterationFinishedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(Instant completedAt) {
        this.completedAt = completedAt;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getServiceMetricsCount() {
        return serviceMetricsCount;
    }

    public void setServiceMetricsCount(Integer serviceMetricsCount) {
        this.serviceMetricsCount = serviceMetricsCount;
    }

    public Integer getAppMetricsCount() {
        return appMetricsCount;
    }

    public void setAppMetricsCount(Integer appMetricsCount) {
        this.appMetricsCount = appMetricsCount;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public Integer getProductId() {
        return productId;
    }

    public void setProductId(Integer productId) {
        this.productId = productId;
    }

    public Integer getContainerId() {
        return containerId;
    }

    public void setContainerId(Integer containerId) {
        this.containerId = containerId;
    }

    public Integer getEnvironmentId() {
        return environmentId;
    }

    public void setEnvironmentId(Integer environmentId) {
        this.environmentId = environmentId;
    }

    public Integer getOkdId() {
        return okdId;
    }

    public void setOkdId(Integer okdId) {
        this.okdId = okdId;
    }

    public Integer getVirtualMachineId() {
        return virtualMachineId;
    }

    public void setVirtualMachineId(Integer virtualMachineId) {
        this.virtualMachineId = virtualMachineId;
    }

    public Integer getMetricId() {
        return metricId;
    }

    public void setMetricId(Integer metricId) {
        this.metricId = metricId;
    }
}

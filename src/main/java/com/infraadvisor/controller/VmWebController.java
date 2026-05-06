package com.infraadvisor.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.infraadvisor.dto.InfraDtos;
import com.infraadvisor.dto.InfraDtos.MetricStatusRow;
import com.infraadvisor.dto.InfraDtos.OkResponse;
import com.infraadvisor.dto.InfraDtos.VmCreateBody;
import com.infraadvisor.dto.InfraDtos.VmPatchBody;
import com.infraadvisor.dto.InfraDtos.VmRow;
import com.infraadvisor.dto.InfraDtos.OkdVmMetricTemplateBody;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.repository.MetricCatalogRepository;
import com.infraadvisor.repository.VirtualMachineEntityRepository;
import com.infraadvisor.service.InfraMutationService;
import com.infraadvisor.service.OkdVmMetricCollectService;
import com.infraadvisor.util.RequestParamInt;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Виртуальные машины и их метрики.
 *
 * <p>Вынесено из бывшего монолитного {@code InfraWebController}.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "VM", description = "Виртуальные машины и параметры сбора метрик.")
public class VmWebController {

    private final VirtualMachineEntityRepository virtualMachineEntityRepository;
    private final InfraMutationService infraMutationService;
    private final OkdVmMetricCollectService okdVmMetricCollectService;
    private final MetricCatalogRepository metricCatalogRepository;
    private final JdbcTemplate jdbc;

    @Operation(summary = "Список виртуальных машин")
    @OpenApiDoc.Ok200
    @GetMapping("/virtual-machine")
    public List<VmRow> listVirtualMachines(
            @RequestParam(required = false) String productId,
            @RequestParam(required = false, name = "product_id") String productIdSnake,
            @RequestParam(required = false) String environmentId,
            @RequestParam(required = false, name = "environment_id") String environmentIdSnake) {
        Integer pid = RequestParamInt.optionalInt(productId, productIdSnake);
        Integer eid = RequestParamInt.optionalInt(environmentId, environmentIdSnake);
        return virtualMachineEntityRepository.listForFilters(pid, eid).stream().map(VmWebController::vmListRowToDto).toList();
    }

    private static VmRow vmListRowToDto(VirtualMachineEntityRepository.VmListRow r) {
        return new VmRow(
                r.getId(),
                r.getHostName(),
                r.getIp(),
                r.getProductEnvironmentId(),
                r.getProductId(),
                r.getEnvironmentId());
    }

    @Operation(summary = "Создать виртуальную машину в PEC")
    @OpenApiDoc.Created201
    @PostMapping("/virtual-machine")
    @ResponseStatus(HttpStatus.CREATED)
    public VmRow createVirtualMachine(@RequestBody VmCreateBody body) {
        return infraMutationService.createVirtualMachine(body);
    }

    @Operation(summary = "Частично обновить VM (host_name / ip)")
    @OpenApiDoc.Mutate200
    @PatchMapping("/virtual-machine/{id}")
    public VmRow patchVirtualMachine(@PathVariable int id, @RequestBody VmPatchBody body) {
        return infraMutationService.patchVirtualMachine(id, body);
    }

    @Operation(summary = "Удалить виртуальную машину")
    @OpenApiDoc.Delete204
    @DeleteMapping("/virtual-machine/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteVirtualMachine(@PathVariable int id) {
        infraMutationService.deleteVirtualMachine(id);
    }

    @Operation(summary = "Метрики VM для UI")
    @OpenApiDoc.GetById
    @GetMapping("/virtual-machine/{id}/metrics")
    public List<MetricStatusRow> vmMetrics(@PathVariable int id, @RequestParam(required = false) String catalogInfraType) {
        return okdVmMetricCollectService.metricsForVirtualMachine(id, catalogInfraType);
    }

    @Operation(summary = "Инициализировать конфиги метрик для VM")
    @OpenApiDoc.Mutate200
    @PostMapping("/virtual-machine/{id}/metrics/init")
    public List<MetricStatusRow> initVmMetrics(@PathVariable int id, @RequestParam(required = false) String catalogInfraType) {
        okdVmMetricCollectService.initForVirtualMachine(id);
        return okdVmMetricCollectService.metricsForVirtualMachine(id, catalogInfraType);
    }

    @Operation(summary = "Включить или выключить метрику на VM")
    @OpenApiDoc.Mutate200
    @PatchMapping("/virtual-machine/{vid}/metrics/{mid}/toggle")
    public OkResponse toggleVmMetric(@PathVariable int vid, @PathVariable int mid, @RequestParam boolean enabled) {
        okdVmMetricCollectService.toggleVirtualMachineMetric(vid, mid, enabled);
        return new OkResponse(true);
    }

    @Operation(summary = "Шаблон Prometheus request_data для метрики VM")
    @OpenApiDoc.Mutate200
    @PostMapping("/virtual-machine/{vid}/metrics/{mid}/template")
    public OkResponse saveVmMetricTemplate(
            @PathVariable int vid, @PathVariable int mid, @RequestBody OkdVmMetricTemplateBody body) {
        boolean enabled = InfraDtos.okdVmTemplateEnabledOrDefault(body.enabled());
        JsonNode rd = body.requestData();
        String rdStr = InfraDtos.jsonNodeToJsonbStringOrNull(rd);

        virtualMachineEntityRepository.findById(vid).orElseThrow(() -> new NotFoundException("virtual-machine"));
        metricCatalogRepository.findById(mid).orElseThrow(() -> new NotFoundException("metric"));
        // Иначе воркер коллектора не построит задачи: collect_target нужен для каждой цели сбора.
        okdVmMetricCollectService.resolveOrInsertVmCollectTarget(vid);

        jdbc.update(
                """
                INSERT INTO virtual_machine_collect_config (virtual_machine_id, metric_id, handler_type, request_data, interval_sec, enabled)
                VALUES (?, ?, 'prometheus', ?::jsonb, NULL, ?)
                ON CONFLICT ON CONSTRAINT vm_collect_config_vm_metric_key
                DO UPDATE SET request_data = EXCLUDED.request_data, enabled = EXCLUDED.enabled
                """,
                vid,
                mid,
                rdStr,
                enabled);
        return new OkResponse(true);
    }

    @Operation(summary = "Сбросить шаблон request_data метрики VM")
    @OpenApiDoc.Mutate200
    @PatchMapping("/virtual-machine/{vid}/metrics/{mid}/reset-template")
    public OkResponse resetVmMetricTemplate(@PathVariable int vid, @PathVariable int mid) {
        virtualMachineEntityRepository.findById(vid).orElseThrow(() -> new NotFoundException("virtual-machine"));
        metricCatalogRepository.findById(mid).orElseThrow(() -> new NotFoundException("metric"));
        jdbc.update(
                "UPDATE virtual_machine_collect_config SET request_data = NULL WHERE virtual_machine_id = ? AND metric_id = ?",
                vid,
                mid);
        return new OkResponse(true);
    }
}


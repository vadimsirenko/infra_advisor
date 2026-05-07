package com.infraadvisor.controller;

import com.infraadvisor.dto.InfraDtos.VmCreateBody;
import com.infraadvisor.dto.InfraDtos.VmPatchBody;
import com.infraadvisor.dto.InfraDtos.VmRow;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.repository.VirtualMachineEntityRepository;
import com.infraadvisor.service.InfraMutationService;
import com.infraadvisor.service.TagLinkService;
import com.infraadvisor.util.RequestParamInt;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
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
 * CRUD виртуальных машин в PEC.
 *
 * <p>Метрики и шаблоны сбора — в {@link VirtualMachineMetricsWebController}.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "VM", description = "Виртуальные машины (список, создание, изменение, удаление).")
public class VmWebController {

    private final VirtualMachineEntityRepository virtualMachineEntityRepository;
    private final InfraMutationService infraMutationService;
    private final TagLinkService tagLinkService;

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
        return virtualMachineEntityRepository.listForFilters(pid, eid).stream()
                .map(this::vmListRowToDto)
                .toList();
    }

    private VmRow vmListRowToDto(VirtualMachineEntityRepository.VmListRow r) {
        return new VmRow(
                r.getId(),
                r.getHostName(),
                r.getIp(),
                r.getProductEnvironmentId(),
                r.getProductId(),
                r.getEnvironmentId(),
                tagLinkService.vmTags(r.getId()));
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
}

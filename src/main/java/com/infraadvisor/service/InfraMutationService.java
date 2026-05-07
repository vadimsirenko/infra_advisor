package com.infraadvisor.service;

import com.infraadvisor.domain.OkdEntity;
import com.infraadvisor.domain.ProductEnvironment;
import com.infraadvisor.domain.VirtualMachineEntity;
import com.infraadvisor.dto.InfraDtos;
import com.infraadvisor.exception.NotFoundException;
import com.fasterxml.jackson.databind.JsonNode;
import com.infraadvisor.repository.EnvironmentRepository;
import com.infraadvisor.repository.OkdEntityRepository;
import com.infraadvisor.repository.ProductEnvironmentRepository;
import com.infraadvisor.repository.ProductRepository;
import com.infraadvisor.repository.VirtualMachineEntityRepository;
import com.infraadvisor.util.AfterCommit;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Изменение инфраструктуры (OKD, VM) с границей транзакции на уровне сервиса, а не HTTP-контроллера.
 */
@Service
@RequiredArgsConstructor
public class InfraMutationService {

    private final OkdEntityRepository okdEntityRepository;
    private final VirtualMachineEntityRepository virtualMachineEntityRepository;
    private final ProductEnvironmentRepository productEnvironmentRepository;
    private final ProductRepository productRepository;
    private final EnvironmentRepository environmentRepository;
    private final OkdVmMetricCollectService okdVmMetricCollectService;
    private final TagLinkService tagLinkService;

    @Transactional
    public InfraDtos.OkdRow patchOkdNamespace(int id, InfraDtos.OkdNamespacePatchBody body) {
        if (body.namespace() == null || body.namespace().isBlank()) {
            throw new IllegalArgumentException("Укажите непустой namespace");
        }
        OkdEntity okd = okdEntityRepository.findById(id).orElseThrow(() -> new NotFoundException("okd"));
        okd.setNamespace(body.namespace().trim());
        okdEntityRepository.save(okd);
        ProductEnvironment pec = okd.getProductEnvironment();
        return new InfraDtos.OkdRow(
                okd.getId(),
                okd.getNamespace(),
                pec.getId(),
                pec.getApplicationId(),
                pec.getContourTypeId(),
                tagLinkService.okdTags(okd.getId()));
    }

    @Transactional
    public void deleteOkd(int id) {
        OkdEntity okd = okdEntityRepository.findById(id).orElseThrow(() -> new NotFoundException("okd"));
        okdEntityRepository.delete(okd);
    }

    @Transactional
    public InfraDtos.VmRow createVirtualMachine(InfraDtos.VmCreateBody body) {
        Integer pid = body.productId();
        Integer eid = body.environmentId();
        if (pid == null || eid == null) {
            throw new IllegalArgumentException("Укажите product_id и environment_id");
        }
        String host =
                body.hostName() == null || body.hostName().isBlank() ? null : body.hostName().trim();
        String ip = body.ip() == null || body.ip().isBlank() ? null : body.ip().trim();
        if (host == null && ip == null) {
            throw new IllegalArgumentException("Укажите host_name и/или ip");
        }
        ProductEnvironment pec = findOrCreatePec(pid, eid);
        VirtualMachineEntity v = new VirtualMachineEntity();
        v.setProductEnvironment(pec);
        v.setHostName(host);
        v.setIp(ip);
        VirtualMachineEntity saved = virtualMachineEntityRepository.saveAndFlush(v);
        int vmId = saved.getId();
        // По умолчанию у VM должен быть хотя бы один тэг: считаем, что это linux (если не задано иначе).
        // Важно: делаем в этой же транзакции, чтобы объект сразу был «валидным» для матчинга метрик/правил.
        tagLinkService.setVmTags(vmId, List.of("linux"));
        // Инициализацию метрик — после коммита транзакции вызывающего кода (например длинный импорт CSV):
        // иначе JDBC в init может не «увидеть» только что вставленную virtual_machine, и не появятся
        // collect_target / virtual_machine_collect_config.
        AfterCommit.run(() -> okdVmMetricCollectService.initForVirtualMachine(vmId));
        return vmEntityToDto(saved);
    }

    @Transactional
    public InfraDtos.VmRow patchVirtualMachine(int id, InfraDtos.VmPatchBody body) {
        VirtualMachineEntity v =
                virtualMachineEntityRepository.findById(id).orElseThrow(() -> new NotFoundException("virtual-machine"));
        boolean any = false;
        if (body.hostName() != null) {
            JsonNode n = body.hostName();
            v.setHostName(n.isNull() || n.asText("").isBlank() ? null : n.asText().trim());
            any = true;
        }
        if (body.ip() != null) {
            JsonNode n = body.ip();
            v.setIp(n.isNull() || n.asText("").isBlank() ? null : n.asText().trim());
            any = true;
        }
        if (!any) {
            throw new IllegalArgumentException("Укажите host_name и/или ip для изменения");
        }
        if ((v.getHostName() == null || v.getHostName().isBlank())
                && (v.getIp() == null || v.getIp().isBlank())) {
            throw new IllegalArgumentException("После изменения должны остаться host_name и/или ip");
        }
        virtualMachineEntityRepository.save(v);
        return vmEntityToDto(v);
    }

    @Transactional
    public void deleteVirtualMachine(int id) {
        VirtualMachineEntity v =
                virtualMachineEntityRepository.findById(id).orElseThrow(() -> new NotFoundException("virtual-machine"));
        virtualMachineEntityRepository.delete(v);
    }

    private ProductEnvironment findOrCreatePec(int productId, int environmentId) {
        productRepository.findById(productId).orElseThrow(() -> new NotFoundException("product"));
        environmentRepository.findById(environmentId).orElseThrow(() -> new NotFoundException("environment"));
        return productEnvironmentRepository
                .findFirstByApplicationIdAndContourTypeId(productId, environmentId)
                .orElseGet(
                        () -> {
                            ProductEnvironment c = new ProductEnvironment();
                            c.setApplicationId(productId);
                            c.setContourTypeId(environmentId);
                            return productEnvironmentRepository.save(c);
                        });
    }

    private InfraDtos.VmRow vmEntityToDto(VirtualMachineEntity v) {
        ProductEnvironment pec = v.getProductEnvironment();
        return new InfraDtos.VmRow(
                v.getId(),
                v.getHostName(),
                v.getIp(),
                pec.getId(),
                pec.getApplicationId(),
                pec.getContourTypeId(),
                tagLinkService.vmTags(v.getId()));
    }
}

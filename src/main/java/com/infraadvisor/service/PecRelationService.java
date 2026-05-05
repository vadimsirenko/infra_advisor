package com.infraadvisor.service;

import com.infraadvisor.domain.ProductEnvironment;
import com.infraadvisor.domain.MonitoredService;
import com.infraadvisor.domain.Okd;
import com.infraadvisor.domain.OkdEntity;
import com.infraadvisor.domain.OkdPodEntity;
import com.infraadvisor.domain.Pod;
import com.infraadvisor.domain.VirtualMachine;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.repository.MonitoredServiceRepository;
import com.infraadvisor.repository.ProductEnvironmentRepository;
import com.infraadvisor.repository.VirtualMachineEntityRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class PecRelationService {

    private final ProductEnvironmentRepository productEnvironmentRepository;
    private final MonitoredServiceRepository monitoredServiceRepository;
    private final VirtualMachineEntityRepository virtualMachineEntityRepository;
    private final OkdVmMetricCollectService okdVmMetricCollectService;

    /**
     * Заполняет {@link OkdEntity#getPods()} по записи {@link Okd#pods()} (нужен уже сохранённый PEC с
     * {@link OkdEntity} и ссылки на {@link MonitoredService}).
     */
    @Transactional
    public ProductEnvironment syncOkdPods(int pecId, Okd fullOkd) {
        if (fullOkd == null || fullOkd.pods() == null || fullOkd.pods().isEmpty()) {
            return productEnvironmentRepository.findById(pecId).orElseThrow();
        }
        ProductEnvironment pec = productEnvironmentRepository.findById(pecId).orElseThrow();
        OkdEntity okd = pec.getOkdEntity();
        if (okd == null) {
            return pec;
        }
        okd.getPods().clear();
        for (Pod p : fullOkd.pods()) {
            if (p == null || p.serviceId() == null) {
                continue;
            }
            MonitoredService svc =
                    monitoredServiceRepository
                            .findById(p.serviceId())
                            .orElseThrow(() -> new NotFoundException("service " + p.serviceId()));
            OkdPodEntity e = new OkdPodEntity();
            e.setOkd(okd);
            e.setService(svc);
            okd.getPods().add(e);
        }
        return productEnvironmentRepository.save(pec);
    }

    /**
     * Для сидеров/миграций: заменяет весь список ВМ (после очистки orphanRemoval).
     */
    @Transactional
    public void replaceVirtualMachines(int pecId, List<VirtualMachine> vms) {
        ProductEnvironment pec = productEnvironmentRepository.findById(pecId).orElseThrow();
        pec.setVirtualMachine(vms);
        productEnvironmentRepository.save(pec);
        ensureCollectConfigsForPec(pecId);
    }

    /**
     * После сохранения PEC из UI/домена: для OKD и каждой ВМ этого контура создаём collect_target и
     * включённые Prometheus-конфиги (как при POST /virtual-machine и «Синхронизировать»). Иначе ручной
     * сбор в CollectorRunWorker не находит enabled-метрик.
     *
     * <p>Ошибка {@code initForOkd} не должна блокировать инициализацию ВМ на том же PEC (иначе после импорта
     * CSV остаются ВМ без collect_target / virtual_machine_collect_config).
     */
    @Transactional
    public void ensureCollectConfigsForPec(int pecId) {
        ensureCollectConfigsForPecInternal(pecId, true);
    }

    /**
     * То же заполнение метрик, но без «проглатывания» ошибок: для импорта CSV в одной транзакции — любой сбой
     * должен откатить весь файл.
     */
    @Transactional
    public void ensureCollectConfigsForPecStrict(int pecId) {
        ensureCollectConfigsForPecInternal(pecId, false);
    }

    private void ensureCollectConfigsForPecInternal(int pecId, boolean lenient) {
        ProductEnvironment pec = productEnvironmentRepository.findById(pecId).orElseThrow();
        OkdEntity okd = pec.getOkdEntity();
        if (okd != null && okd.getId() != null) {
            if (lenient) {
                try {
                    okdVmMetricCollectService.initForOkd(okd.getId());
                } catch (RuntimeException ex) {
                    log.error(
                            "ensureCollectConfigsForPec: initForOkd не удался (pec_id={}, okd_id={}), продолжаем с ВМ",
                            pecId,
                            okd.getId(),
                            ex);
                }
            } else {
                okdVmMetricCollectService.initForOkd(okd.getId());
            }
        }
        for (var vm : virtualMachineEntityRepository.findByProductEnvironment_IdOrderByIdAsc(pecId)) {
            if (vm.getId() == null) {
                continue;
            }
            if (lenient) {
                try {
                    okdVmMetricCollectService.initForVirtualMachine(vm.getId());
                } catch (RuntimeException ex) {
                    log.error(
                            "ensureCollectConfigsForPec: initForVirtualMachine не удался (pec_id={}, virtual_machine_id={})",
                            pecId,
                            vm.getId(),
                            ex);
                }
            } else {
                okdVmMetricCollectService.initForVirtualMachine(vm.getId());
            }
        }
    }
}

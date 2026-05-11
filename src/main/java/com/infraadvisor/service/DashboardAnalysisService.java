package com.infraadvisor.service;

import com.infraadvisor.domain.InfraTypeCodes;
import com.infraadvisor.dto.AnalyzeDtos.DashboardAnalysisCard;
import com.infraadvisor.dto.AnalyzeDtos.DashboardAnalysisRunRequest;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import com.infraadvisor.dto.ResourceSnapshotDtos.RankedFiredRule;
import com.infraadvisor.dto.ResourceSnapshotDtos.ResourceSnapshotBundle;
import com.infraadvisor.repository.OkdEntityRepository;
import com.infraadvisor.repository.VirtualMachineEntityRepository;
import com.infraadvisor.service.analysis.AnalysisWindowDefaults;
import com.infraadvisor.service.snapshot.AnalysisSnapshotRepository;
import com.infraadvisor.service.snapshot.ResourceAnalysisSnapshotRepository;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Сводка дашборда: VM/OKD/контейнеры — только из таблицы единого снэпшота по collect_target;
 * при отсутствии снэпшота — постановка в очередь на окно по умолчанию.
 */
@Service
@RequiredArgsConstructor
public class DashboardAnalysisService {

    private final AnalysisService analysisService;
    private final AnalysisSnapshotRepository snapshotRepository;
    private final ResourceAnalysisSnapshotRepository resourceSnapshotRepository;
    private final VirtualMachineEntityRepository virtualMachineEntityRepository;
    private final OkdEntityRepository okdEntityRepository;
    private final OkdVmMetricCollectService okdVmMetricCollectService;

    @Transactional
    public List<DashboardAnalysisCard> run(DashboardAnalysisRunRequest req) {
        if (req.productId() == null || req.environmentId() == null) {
            throw new IllegalArgumentException("Для дашборда укажите product_id и environment_id");
        }
        Integer pid = req.productId();
        Integer eid = req.environmentId();
        Set<String> effective = AnalysisService.normalizedInfraFilter(req.infraTypes());

        List<DashboardAnalysisCard> out = new ArrayList<>();

        List<String> serviceInfras = List.of(InfraTypeCodes.OKD_CONTAINER, InfraTypeCodes.DOCKER, InfraTypeCodes.KEYCLOAK);
        List<String> selectedService = serviceInfras.stream().filter(effective::contains).toList();
        if (!selectedService.isEmpty()) {
            List<String> lowered =
                    selectedService.stream().map(s -> s.toLowerCase(java.util.Locale.ROOT)).toList();
            List<ResourceSnapshotBundle> bundles =
                    resourceSnapshotRepository.loadLatestContainerBundlesForDashboard(pid, eid, lowered);
            for (ResourceSnapshotBundle b : bundles) {
                List<ServiceRecommendation> recs =
                        b.firedRules().stream().map(RankedFiredRule::recommendation).toList();
                var row = b.sizingRow();
                String code =
                        row != null && row.resourceName() != null && !row.resourceName().isBlank()
                                ? row.resourceName()
                                : (row != null && row.productCode() != null ? row.productCode() : "svc");
                String name =
                        row != null && row.resourceName() != null && !row.resourceName().isBlank()
                                ? row.resourceName()
                                : "";
                Integer sid = row != null ? row.resourceCardId() : null;
                if (sid == null) {
                    continue;
                }
                out.add(
                        new DashboardAnalysisCard(
                                "container",
                                "svc:" + sid,
                                b.infraType(),
                                b.productId(),
                                b.environmentId(),
                                code,
                                name,
                                sid,
                                null,
                                null,
                                b.loadScore(),
                                b.hasIssues(),
                                b.sizingRow(),
                                recs));
            }
            analysisService.enqueueMissingContainerSnapshotsForProductEnv(pid, eid, effective);
        }

        OffsetDateTime defFrom = AnalysisWindowDefaults.snapshotFromInclusiveUtc();
        OffsetDateTime defTo = AnalysisWindowDefaults.snapshotToInclusiveUtc();

        if (effective.contains(InfraTypeCodes.VM)) {
            List<VirtualMachineEntityRepository.VmListRow> vms =
                    virtualMachineEntityRepository.listForFilters(pid, eid);
            for (VirtualMachineEntityRepository.VmListRow v : vms) {
                if (snapshotRepository.findLatestReadyRunId(InfraTypeCodes.VM, v.getId(), null) == null) {
                    Integer ctId = okdVmMetricCollectService.resolveOrInsertVmCollectTarget(v.getId());
                    if (ctId == null) {
                        continue;
                    }
                    snapshotRepository.enqueueRunIfAbsent(
                            InfraTypeCodes.VM,
                            v.getId(),
                            null,
                            defFrom,
                            defTo,
                            v.getProductId(),
                            v.getEnvironmentId(),
                            ctId,
                            "");
                }
            }
            List<Integer> vmIds = vms.stream().map(VirtualMachineEntityRepository.VmListRow::getId).toList();
            Map<Integer, ResourceSnapshotBundle> vmBundles =
                    resourceSnapshotRepository.loadLatestBundlesByVirtualMachineIds(vmIds);
            for (VirtualMachineEntityRepository.VmListRow v : vms) {
                ResourceSnapshotBundle b = vmBundles.get(v.getId());
                if (b == null) {
                    continue;
                }
                List<ServiceRecommendation> recs =
                        b.firedRules().stream().map(RankedFiredRule::recommendation).toList();
                String title = vmTitle(v);
                out.add(
                        new DashboardAnalysisCard(
                                "resource",
                                "vm:" + v.getId(),
                                InfraTypeCodes.VM,
                                b.productId(),
                                b.environmentId(),
                                title,
                                "",
                                null,
                                InfraTypeCodes.VM,
                                v.getId(),
                                b.loadScore(),
                                b.hasIssues(),
                                b.sizingRow(),
                                recs));
            }
        }

        if (effective.contains(InfraTypeCodes.OKD)) {
            List<OkdEntityRepository.OkdListRow> okds = okdEntityRepository.listForFilters(pid, eid);
            for (OkdEntityRepository.OkdListRow o : okds) {
                if (snapshotRepository.findLatestReadyRunId(InfraTypeCodes.OKD, null, o.getId()) == null) {
                    Integer ctId = okdVmMetricCollectService.resolveOrInsertOkdCollectTarget(o.getId());
                    if (ctId == null) {
                        continue;
                    }
                    snapshotRepository.enqueueRunIfAbsent(
                            InfraTypeCodes.OKD,
                            null,
                            o.getId(),
                            defFrom,
                            defTo,
                            o.getProductId(),
                            o.getEnvironmentId(),
                            ctId,
                            "");
                }
            }
            List<Integer> okdIdList = okds.stream().map(OkdEntityRepository.OkdListRow::getId).toList();
            Map<Integer, ResourceSnapshotBundle> okdBundles =
                    resourceSnapshotRepository.loadLatestBundlesByOkdIds(okdIdList);
            for (OkdEntityRepository.OkdListRow o : okds) {
                ResourceSnapshotBundle b = okdBundles.get(o.getId());
                if (b == null) {
                    continue;
                }
                List<ServiceRecommendation> recs =
                        b.firedRules().stream().map(RankedFiredRule::recommendation).toList();
                String title = okdTitle(o);
                out.add(
                        new DashboardAnalysisCard(
                                "resource",
                                "okd:" + o.getId(),
                                InfraTypeCodes.OKD,
                                b.productId(),
                                b.environmentId(),
                                title,
                                "",
                                null,
                                InfraTypeCodes.OKD,
                                o.getId(),
                                b.loadScore(),
                                b.hasIssues(),
                                b.sizingRow(),
                                recs));
            }
        }

        out.sort(
                Comparator.comparing((DashboardAnalysisCard c) -> !c.hasIssues())
                        .thenComparing(DashboardAnalysisCard::loadScore, Comparator.reverseOrder()));
        return out;
    }

    private static String vmTitle(VirtualMachineEntityRepository.VmListRow vm) {
        String label = (vm.getHostName() != null ? vm.getHostName() : "");
        if (label.isBlank() && vm.getIp() != null) {
            label = vm.getIp();
        }
        label = label.trim();
        return label.isEmpty() ? "VM" : label;
    }

    private static String okdTitle(OkdEntityRepository.OkdListRow okd) {
        String ns = okd.getNamespace() != null ? okd.getNamespace().trim() : "";
        return ns.isEmpty() ? "OKD" : ns;
    }
}

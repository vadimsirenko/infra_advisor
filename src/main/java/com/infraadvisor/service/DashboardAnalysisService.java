package com.infraadvisor.service;

import com.infraadvisor.domain.InfraTypeCodes;
import com.infraadvisor.dto.AnalyzeDtos.AnalyzeRequest;
import com.infraadvisor.dto.AnalyzeDtos.DashboardAnalysisCard;
import com.infraadvisor.dto.AnalyzeDtos.DashboardAnalysisRunRequest;
import com.infraadvisor.dto.AnalyzeDtos.ServiceAnalysisResult;
import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import com.infraadvisor.repository.OkdEntityRepository;
import com.infraadvisor.repository.VirtualMachineEntityRepository;
import com.infraadvisor.service.ResourceCardRecommendationPolicy;
import com.infraadvisor.service.analysis.AnalysisWindowDefaults;
import com.infraadvisor.service.snapshot.AnalysisSnapshotRepository;
import com.infraadvisor.service.snapshot.AnalysisSnapshotRepository.LatestResourceRunRow;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Сводка дашборда: контейнеры — анализ за окно по умолчанию; VM/OKD — последние успешные снапшоты
 * (при отсутствии — постановка в очередь на то же окно).
 */
@Service
@RequiredArgsConstructor
public class DashboardAnalysisService {

    private final AnalysisService analysisService;
    private final AnalysisSnapshotRepository snapshotRepository;
    private final VirtualMachineEntityRepository virtualMachineEntityRepository;
    private final OkdEntityRepository okdEntityRepository;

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
            String cat =
                    selectedService.size() == 1
                            ? selectedService.get(0)
                            : null;
            if (InfraTypeCodes.OKD.equals(cat)) {
                cat = InfraTypeCodes.OKD_CONTAINER;
            }
            String fromTs =
                    AnalysisWindowDefaults.analyzeFromInclusiveUtc().toString();
            String toTs = AnalysisWindowDefaults.analyzeToInclusiveUtc().toString();
            AnalyzeRequest areq =
                    new AnalyzeRequest(fromTs, toTs, null, pid, eid, cat, null, null, null);
            List<ServiceAnalysisResult> svcResults = analysisService.analyze(areq);
            for (ServiceAnalysisResult s : svcResults) {
                out.add(
                        new DashboardAnalysisCard(
                                "container",
                                "svc:" + s.serviceId(),
                                s.infraType(),
                                s.productId(),
                                s.environmentId(),
                                s.serviceCode(),
                                s.serviceName() != null ? s.serviceName() : "",
                                s.serviceId(),
                                null,
                                null,
                                s.loadScore(),
                                s.hasIssues(),
                                s.recommendations()));
            }
        }

        OffsetDateTime defFrom = AnalysisWindowDefaults.snapshotFromInclusiveUtc();
        OffsetDateTime defTo = AnalysisWindowDefaults.snapshotToInclusiveUtc();

        if (effective.contains(InfraTypeCodes.VM)) {
            List<VirtualMachineEntityRepository.VmListRow> vms =
                    virtualMachineEntityRepository.listForFilters(pid, eid);
            List<Integer> vmIds = vms.stream().map(VirtualMachineEntityRepository.VmListRow::getId).toList();
            for (VirtualMachineEntityRepository.VmListRow v : vms) {
                if (snapshotRepository.findLatestReadyRunId(InfraTypeCodes.VM, v.getId(), null) == null) {
                    snapshotRepository.enqueueRunIfAbsent(
                            InfraTypeCodes.VM,
                            v.getId(),
                            null,
                            defFrom,
                            defTo,
                            v.getProductId(),
                            v.getEnvironmentId(),
                            null,
                            "");
                }
            }
            if (!vmIds.isEmpty()) {
                List<LatestResourceRunRow> runs = snapshotRepository.findLatestSuccessRunsForVmIds(vmIds);
                List<Long> runIds = runs.stream().map(LatestResourceRunRow::runId).toList();
                Map<Long, List<ServiceRecommendation>> recsByRun =
                        snapshotRepository.loadRecommendationsForRuns(runIds);
                Map<Long, ResourceSizingRow> sizingByRun = snapshotRepository.loadSizingRowsForRuns(runIds);
                Map<Integer, VirtualMachineEntityRepository.VmListRow> vmById =
                        vms.stream().collect(Collectors.toMap(VirtualMachineEntityRepository.VmListRow::getId, v -> v, (a, b) -> a));
                for (LatestResourceRunRow r : runs) {
                    VirtualMachineEntityRepository.VmListRow vm = vmById.get(r.virtualMachineId());
                    String title = vm != null ? vmTitle(vm) : "VM";
                    ResourceSizingRow sz = sizingByRun.get(r.runId());
                    List<ServiceRecommendation> raw = recsByRun.getOrDefault(r.runId(), List.of());
                    List<ServiceRecommendation> recs =
                            ResourceCardRecommendationPolicy.effectiveRecommendations(sz, raw);
                    double rawLs = r.loadScore() != null ? r.loadScore() : 0.0;
                    double ls = ResourceCardRecommendationPolicy.effectiveLoadScore(sz, raw, rawLs);
                    boolean hi = ResourceCardRecommendationPolicy.effectiveHasIssues(sz, raw);
                    out.add(
                            new DashboardAnalysisCard(
                                    "resource",
                                    "vm:" + r.virtualMachineId(),
                                    InfraTypeCodes.VM,
                                    r.productId(),
                                    r.environmentId(),
                                    title,
                                    "",
                                    null,
                                    InfraTypeCodes.VM,
                                    r.virtualMachineId(),
                                    ls,
                                    hi,
                                    recs));
                }
            }
        }

        if (effective.contains(InfraTypeCodes.OKD)) {
            List<OkdEntityRepository.OkdListRow> okds = okdEntityRepository.listForFilters(pid, eid);
            List<Integer> okdIds = okds.stream().map(OkdEntityRepository.OkdListRow::getId).toList();
            for (OkdEntityRepository.OkdListRow o : okds) {
                if (snapshotRepository.findLatestReadyRunId(InfraTypeCodes.OKD, null, o.getId()) == null) {
                    snapshotRepository.enqueueRunIfAbsent(
                            InfraTypeCodes.OKD,
                            null,
                            o.getId(),
                            defFrom,
                            defTo,
                            o.getProductId(),
                            o.getEnvironmentId(),
                            null,
                            "");
                }
            }
            if (!okdIds.isEmpty()) {
                List<LatestResourceRunRow> runs = snapshotRepository.findLatestSuccessRunsForOkdIds(okdIds);
                List<Long> runIds = runs.stream().map(LatestResourceRunRow::runId).toList();
                Map<Long, List<ServiceRecommendation>> recsByRun =
                        snapshotRepository.loadRecommendationsForRuns(runIds);
                Map<Long, ResourceSizingRow> sizingByRun = snapshotRepository.loadSizingRowsForRuns(runIds);
                Map<Integer, OkdEntityRepository.OkdListRow> okdById =
                        okds.stream().collect(Collectors.toMap(OkdEntityRepository.OkdListRow::getId, o -> o, (a, b) -> a));
                for (LatestResourceRunRow r : runs) {
                    OkdEntityRepository.OkdListRow okd = okdById.get(r.okdId());
                    String title = okd != null ? okdTitle(okd) : "OKD";
                    ResourceSizingRow sz = sizingByRun.get(r.runId());
                    List<ServiceRecommendation> raw = recsByRun.getOrDefault(r.runId(), List.of());
                    List<ServiceRecommendation> recs =
                            ResourceCardRecommendationPolicy.effectiveRecommendations(sz, raw);
                    double rawLs = r.loadScore() != null ? r.loadScore() : 0.0;
                    double ls = ResourceCardRecommendationPolicy.effectiveLoadScore(sz, raw, rawLs);
                    boolean hi = ResourceCardRecommendationPolicy.effectiveHasIssues(sz, raw);
                    out.add(
                            new DashboardAnalysisCard(
                                    "resource",
                                    "okd:" + r.okdId(),
                                    InfraTypeCodes.OKD,
                                    r.productId(),
                                    r.environmentId(),
                                    title,
                                    "",
                                    null,
                                    InfraTypeCodes.OKD,
                                    r.okdId(),
                                    ls,
                                    hi,
                                    recs));
                }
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

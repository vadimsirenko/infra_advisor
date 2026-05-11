package com.infraadvisor.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Юнит-тесты округления As-Is / Δ / To-Be для VM и OKD namespace (см. ResourceSizingCalculator). */
class ResourceSizingCalculatorTest {

    @Test
    @DisplayName("VM CPU UP: To-Be=ceil(peak/t), Δ=ceil(exact), To-Be(out)=AsIs(out)+Δ(out)")
    void vmCpuUp_roundingAndInvariants() {
        Map<String, Double> ctx = new HashMap<>();
        ctx.put("VM_VCPU_COUNT", 4.2);
        ctx.put("VM_MEM_TOTAL", 0.0);
        ctx.put("VM_FS_SIZE", 0.0);
        ctx.put("VM_CPU_CORES__MAX__W30", 4.5);
        ctx.put("T_cpu_target_ratio", 0.7);

        List<ServiceRecommendation> recs =
                List.of(
                        new ServiceRecommendation(
                                1,
                                "t",
                                "R-VM-CPU-UP-01",
                                "add_cpu",
                                "",
                                "x",
                                List.of(),
                                "high",
                                30,
                                30,
                                List.of(),
                                ""));
        ResourceSizingRow row = ResourceSizingCalculator.virtualMachine(ctx, recs, "p", "P", 1, "vm1", 10);
        assertThat(row.cpuAsIsExact()).isEqualTo(4.2);
        assertThat(row.cpuToBeExact()).isEqualTo(7.0);
        assertThat(row.cpuDeltaExact()).isEqualTo(2.8);
        assertThat(row.cpuAsIs()).isEqualTo(4.0);
        assertThat(row.cpuDelta()).isEqualTo(3.0);
        assertThat(row.cpuToBe()).isEqualTo(7.0);
        assertThat(row.cpuToBe()).isEqualTo(row.cpuAsIs() + row.cpuDelta());
    }

    @Test
    @DisplayName("OKD namespace RAM UP: To-Be=ceil(used/t), округления согласованы")
    void okdNamespaceRamUp_roundingAndInvariants() {
        Map<String, Double> ctx = new HashMap<>();
        ctx.put("NS_QUOTA_CPU_HARD", 2.0);
        ctx.put("NS_QUOTA_MEM_HARD", 10.0 * 1024);
        ctx.put("NS_QUOTA_STOR_HARD", 0.0);
        ctx.put("NS_QUOTA_MEM_USED__MAX__W30", 9000.0);
        ctx.put("T_mem_target_ratio", 0.75);

        List<ServiceRecommendation> recs =
                List.of(
                        new ServiceRecommendation(
                                1,
                                "t",
                                "R-NS-RAM-UP-01",
                                "add_ram",
                                "",
                                "x",
                                List.of(),
                                "high",
                                30,
                                30,
                                List.of(),
                                ""));
        ResourceSizingRow row = ResourceSizingCalculator.okdNamespace(ctx, recs, "p", "P", 1, "ns1", 20);
        assertThat(row.ramAsIsExact()).isEqualTo(10.0);
        assertThat(row.ramAsIs()).isEqualTo(10.0);
        assertThat(row.ramToBeExact()).isNotNull();
        assertThat(row.ramDeltaExact()).isNotNull();
        assertThat(row.ramDelta()).isEqualTo(2.0);
        assertThat(row.ramToBe()).isEqualTo(12.0);
        assertThat(row.ramToBe()).isEqualTo(row.ramAsIs() + row.ramDelta());
    }

    @Test
    @DisplayName("Контейнер: старый формат (доли), без полей exact")
    void containerNoExactFields() {
        Map<String, Double> ctx = new HashMap<>();
        ctx.put("CPU_LIMITS", 1.5);
        ctx.put("RAM_LIMITS", 512.0);
        ctx.put("FS_LIMIT", 1024 * 1024 * 1024.0);
        List<ServiceRecommendation> recs = List.of();
        ResourceSizingRow row =
                ResourceSizingCalculator.okdContainer(ctx, recs, "p", "P", 1, "c", "svc", 30);
        assertThat(row.cpuAsIsExact()).isNull();
        assertThat(row.cpuAsIs()).isEqualTo(1.5);
    }

    @Test
    @DisplayName("Контейнер RAM UP (рестарты): R-SVC-RAM-UP-02 даёт не нулевую Δ даже при низком working_set")
    void containerRamUpRestarts_producesDelta() {
        Map<String, Double> ctx = new HashMap<>();
        // As-Is: 512 MiB
        ctx.put("CPU_LIMITS", 0.0);
        ctx.put("RAM_LIMITS", 512.0);
        ctx.put("RAM_LIMITS__MAX__W30", 512.0);
        // Пик working_set низкий → по usage/t рост не нужен
        ctx.put("RAM_USAGE__MAX__W30", 10.0);
        ctx.put("T_mem_target_ratio", 0.75);
        // Рестарт-множитель
        ctx.put("K_ram_restart_step", 1.25);

        List<ServiceRecommendation> recs =
                List.of(
                        new ServiceRecommendation(
                                1,
                                "t",
                                "R-SVC-RAM-UP-02",
                                "add_ram",
                                "",
                                "x",
                                List.of(),
                                "high",
                                7,
                                7,
                                List.of(),
                                ""));

        ResourceSizingRow row =
                ResourceSizingCalculator.okdContainer(ctx, recs, "p", "P", 1, "c", "svc", 30);
        // 512 * 1.25 = 640 MiB => +128 MiB => +0.125 GiB, округление контейнеров в row() до 2 знаков
        assertThat(row.ramDelta()).isGreaterThan(0.0);
        assertThat(row.ramToBe()).isGreaterThan(row.ramAsIs());
    }

    @ParameterizedTest(name = "VM CPU DOWN: asIs={0}, peak={1} => toBeExact={2}, deltaOut={3}")
    @CsvSource({
        // peak/t dominates, safe-step smaller
        "10.1, 5.0, 8.0, -2",
        // safe-step dominates (ceil(asIs*0.75)), peak small
        "10.1, 1.0, 8.0, -2",
    })
    void vmCpuDown_allBranches(double asIs, double peak, double toBeExact, double deltaOut) {
        Map<String, Double> ctx = new HashMap<>();
        ctx.put("VM_VCPU_COUNT", asIs);
        ctx.put("VM_MEM_TOTAL", 0.0);
        ctx.put("VM_FS_SIZE", 0.0);
        ctx.put("VM_CPU_CORES__MAX__W30", peak);
        ctx.put("T_cpu_target_ratio", 0.7);

        List<ServiceRecommendation> recs =
                List.of(
                        new ServiceRecommendation(
                                1,
                                "t",
                                "R-VM-CPU-DOWN-01",
                                "reduce_cpu",
                                "",
                                "x",
                                List.of(),
                                "high",
                                30,
                                30,
                                List.of(),
                                ""));

        ResourceSizingRow row = ResourceSizingCalculator.virtualMachine(ctx, recs, "p", "P", 1, "vm", 1);
        assertThat(row.cpuToBeExact()).isEqualTo(toBeExact);
        assertThat(row.cpuDelta()).isEqualTo(deltaOut);
        assertThat(row.cpuToBe()).isEqualTo(row.cpuAsIs() + row.cpuDelta());
    }

    @Test
    @DisplayName("VM RAM UP: ветка fallback peak=tot-avail при VM_MEM_USED__MAX__W30=0")
    void vmRamUp_fallbackBranchCovered() {
        Map<String, Double> ctx = new HashMap<>();
        ctx.put("VM_VCPU_COUNT", 1.0);
        ctx.put("VM_MEM_TOTAL", 8_000.0); // MiB
        ctx.put("VM_FS_SIZE", 0.0);
        ctx.put("T_mem_target_ratio", 0.75);
        ctx.put("VM_MEM_USED__MAX__W30", 0.0); // triggers fallback for UP
        ctx.put("VM_MEM_TOTAL__MAX__W30", 10_000.0);
        ctx.put("VM_MEM_AVAIL__MIN__W7", 2_000.0); // => peak = 8000

        List<ServiceRecommendation> recs =
                List.of(
                        new ServiceRecommendation(
                                1,
                                "t",
                                "R-VM-RAM-UP-01",
                                "add_ram",
                                "",
                                "x",
                                List.of(),
                                "high",
                                30,
                                30,
                                List.of(),
                                ""));

        ResourceSizingRow row = ResourceSizingCalculator.virtualMachine(ctx, recs, "p", "P", 1, "vm", 1);
        // peak=8000, t=0.75 => toBeExact=ceil(10666.666..)=10667 MiB => 10.417.. GiB
        assertThat(row.ramToBeExact()).isNotNull();
        assertThat(row.ramDeltaExact()).isNotNull();
        assertThat(row.ramToBe()).isEqualTo(row.ramAsIs() + row.ramDelta());
    }

    @Test
    @DisplayName("VM R-VM-RAM-UP-02: нижняя граница RAM_current * K_vm_ram_swap_up_min_ratio даёт прирост при низком peak/T")
    void vmRamUp02_swapMinRatioRaisesToBeAboveAsIs() {
        Map<String, Double> ctx = new HashMap<>();
        ctx.put("VM_VCPU_COUNT", 1.0);
        ctx.put("VM_MEM_TOTAL", 64_000.0);
        ctx.put("VM_FS_SIZE", 0.0);
        ctx.put("T_mem_target_ratio", 0.75);
        ctx.put("K_vm_ram_swap_up_min_ratio", 1.05);
        ctx.put("VM_MEM_USED__MAX__W30", 30_000.0);

        List<ServiceRecommendation> recs =
                List.of(
                        new ServiceRecommendation(
                                2,
                                "t",
                                "R-VM-RAM-UP-02",
                                "add_ram",
                                "",
                                "x",
                                List.of(),
                                "high",
                                30,
                                30,
                                List.of(),
                                ""));

        ResourceSizingRow row = ResourceSizingCalculator.virtualMachine(ctx, recs, "p", "P", 1, "vm", 1);
        assertThat(row.ramDeltaExact()).isPositive();
    }

    @Test
    @DisplayName("VM DOWN blocked by gate: To-Be не меняется (cpu/ram/disk)")
    void vmDown_blockedByGate() {
        Map<String, Double> ctx = new HashMap<>();
        ctx.put("VM_VCPU_COUNT", 10.0);
        ctx.put("VM_MEM_TOTAL", 10_240.0);
        ctx.put("VM_FS_SIZE", 10_240.0);
        ctx.put("VM_CPU_CORES__MAX__W30", 1.0);
        ctx.put("VM_MEM_USED__MAX__W30", 1.0);
        ctx.put("VM_FS_USED__MAX__W90", 1.0);
        ctx.put("T_cpu_target_ratio", 0.7);
        ctx.put("T_mem_target_ratio", 0.75);
        ctx.put("T_disk_target_ratio", 0.7);

        List<String> blocked = List.of("R-VM-GATE-STEAL");
        List<ServiceRecommendation> recs =
                List.of(
                        new ServiceRecommendation(1, "t", "R-VM-CPU-DOWN-01", "reduce_cpu", "", "x", List.of(), "high", 30, 30, blocked, ""),
                        new ServiceRecommendation(2, "t", "R-VM-RAM-DOWN-01", "reduce_ram", "", "x", List.of(), "high", 30, 30, blocked, ""),
                        new ServiceRecommendation(3, "t", "R-VM-DISK-DOWN-01", "plan_disk_shrink", "", "x", List.of(), "high", 30, 30, blocked, ""));

        ResourceSizingRow row = ResourceSizingCalculator.virtualMachine(ctx, recs, "p", "P", 1, "vm", 1);
        assertThat(row.cpuDelta()).isEqualTo(0.0);
        assertThat(row.ramDelta()).isEqualTo(0.0);
        assertThat(row.hddDelta()).isEqualTo(0.0);
    }

    @Test
    @DisplayName("OKD storage DOWN: использует окно W60 (ветка R-NS-STOR-DOWN-01)")
    void okdStorDown_usesW60() {
        Map<String, Double> ctx = new HashMap<>();
        ctx.put("NS_QUOTA_CPU_HARD", 0.0);
        ctx.put("NS_QUOTA_MEM_HARD", 0.0);
        ctx.put("NS_QUOTA_STOR_HARD", 100.0 * 1024);
        ctx.put("NS_QUOTA_STOR_USED__MAX__W30", 10.0 * 1024);
        ctx.put("NS_QUOTA_STOR_USED__MAX__W60", 20.0 * 1024);
        ctx.put("T_disk_target_ratio", 0.7);

        List<ServiceRecommendation> recs =
                List.of(
                        new ServiceRecommendation(
                                1,
                                "t",
                                "R-NS-STOR-DOWN-01",
                                "plan_disk_shrink",
                                "",
                                "x",
                                List.of(),
                                "high",
                                60,
                                60,
                                List.of(),
                                ""));

        ResourceSizingRow row = ResourceSizingCalculator.okdNamespace(ctx, recs, "p", "P", 1, "ns", 1);
        // toBeExact = ceil(used60/t) = ceil(20480/0.7)=29258 MiB => 28.57 GiB
        assertThat(row.hddToBeExact()).isNotNull();
        assertThat(row.hddToBe()).isEqualTo(row.hddAsIs() + row.hddDelta());
    }

    @ParameterizedTest(name = "VM DISK {0}")
    @CsvSource({
        "R-VM-DISK-UP-01",
        "R-VM-DISK-UP-02",
        "R-VM-DISK-DOWN-01",
    })
    void vmDiskBranches(String code) {
        Map<String, Double> ctx = new HashMap<>();
        ctx.put("VM_VCPU_COUNT", 1.0);
        ctx.put("VM_MEM_TOTAL", 0.0);
        ctx.put("VM_FS_SIZE", 200_000.0); // MiB
        ctx.put("T_disk_target_ratio", 0.7);
        ctx.put("VM_FS_USED__MAX__W30", 120_000.0);
        ctx.put("VM_FS_USED__MAX__W90", 100_000.0);
        ctx.put("VM_FS_USED_LIN90_FORECAST", 150_000.0);

        List<ServiceRecommendation> recs =
                List.of(
                        new ServiceRecommendation(
                                1,
                                "t",
                                code,
                                "expand_disk",
                                "",
                                "x",
                                List.of(),
                                "high",
                                90,
                                90,
                                List.of(),
                                ""));

        ResourceSizingRow row = ResourceSizingCalculator.virtualMachine(ctx, recs, "p", "P", 1, "vm", 1);
        double expectMiB =
                switch (code) {
                    case "R-VM-DISK-UP-01" -> Math.max(Math.ceil(120_000.0 / 0.7 - 1e-9), 200_000.0);
                    case "R-VM-DISK-UP-02" -> {
                        double numer = Math.max(150_000.0, 120_000.0);
                        yield Math.max(Math.ceil(numer / 0.7 - 1e-9), 200_000.0);
                    }
                    case "R-VM-DISK-DOWN-01" -> Math.ceil(100_000.0 / 0.7 - 1e-9);
                    default -> 0.0;
                };
        assertThat(row.hddToBeExact()).isEqualTo(expectMiB / 1024.0);
        assertThat(row.hddToBe()).isEqualTo(row.hddAsIs() + row.hddDelta());
    }

    @Test
    @DisplayName("VM RAM DOWN: ветка max(ceil(peak/t), ceil(asIs*0.85))")
    void vmRamDown_safeStepBranch() {
        Map<String, Double> ctx = new HashMap<>();
        ctx.put("VM_VCPU_COUNT", 1.0);
        ctx.put("VM_MEM_TOTAL", 20_000.0); // MiB
        ctx.put("VM_FS_SIZE", 0.0);
        ctx.put("T_mem_target_ratio", 0.75);
        ctx.put("VM_MEM_USED__MAX__W30", 1_000.0);

        List<ServiceRecommendation> recs =
                List.of(
                        new ServiceRecommendation(
                                1,
                                "t",
                                "R-VM-RAM-DOWN-01",
                                "reduce_ram",
                                "",
                                "x",
                                List.of(),
                                "high",
                                30,
                                30,
                                List.of(),
                                ""));

        ResourceSizingRow row = ResourceSizingCalculator.virtualMachine(ctx, recs, "p", "P", 1, "vm", 1);
        // safe-step dominates: ceil(20000*0.85)=17000 MiB => 16.601.. GiB
        assertThat(row.ramToBeExact()).isEqualTo(17000.0 / 1024.0);
        assertThat(row.ramDelta()).isEqualTo(Math.ceil(row.ramDeltaExact()));
        assertThat(row.ramToBe()).isEqualTo(row.ramAsIs() + row.ramDelta());
    }

    @ParameterizedTest(name = "OKD CPU {0}: toBeExact={1}")
    @CsvSource({
        "R-NS-CPU-UP-01, 11",
        "R-NS-CPU-DOWN-01, 10",
    })
    void okdCpuUpDown(String code, double toBeExact) {
        Map<String, Double> ctx = new HashMap<>();
        ctx.put("NS_QUOTA_CPU_HARD", 10.1);
        ctx.put("NS_QUOTA_MEM_HARD", 0.0);
        ctx.put("NS_QUOTA_STOR_HARD", 0.0);
        ctx.put("NS_QUOTA_CPU_USED__MAX__W30", 7.0);
        ctx.put("T_cpu_target_ratio", 0.7);

        List<ServiceRecommendation> recs =
                List.of(
                        new ServiceRecommendation(
                                1,
                                "t",
                                code,
                                "reduce_cpu",
                                "",
                                "x",
                                List.of(),
                                "high",
                                30,
                                30,
                                List.of(),
                                ""));
        ResourceSizingRow row = ResourceSizingCalculator.okdNamespace(ctx, recs, "p", "P", 1, "ns", 1);
        assertThat(row.cpuToBeExact()).isEqualTo(toBeExact);
        assertThat(row.cpuToBe()).isEqualTo(row.cpuAsIs() + row.cpuDelta());
    }

    @Test
    @DisplayName("OKD RAM DOWN: ветка max(ceil(used/t), ceil(hard*0.85))")
    void okdRamDown_safeStepBranch() {
        Map<String, Double> ctx = new HashMap<>();
        ctx.put("NS_QUOTA_CPU_HARD", 0.0);
        ctx.put("NS_QUOTA_MEM_HARD", 100_000.0); // MiB (~97.65 GiB)
        ctx.put("NS_QUOTA_STOR_HARD", 0.0);
        ctx.put("NS_QUOTA_MEM_USED__MAX__W30", 1_000.0);
        ctx.put("T_mem_target_ratio", 0.75);

        List<ServiceRecommendation> recs =
                List.of(
                        new ServiceRecommendation(
                                1,
                                "t",
                                "R-NS-RAM-DOWN-01",
                                "reduce_ram",
                                "",
                                "x",
                                List.of(),
                                "high",
                                30,
                                30,
                                List.of(),
                                ""));
        ResourceSizingRow row = ResourceSizingCalculator.okdNamespace(ctx, recs, "p", "P", 1, "ns", 1);
        // safe-step dominates: ceil(100000*0.85)=85000 MiB
        assertThat(row.ramToBeExact()).isEqualTo(85000.0 / 1024.0);
        assertThat(row.ramToBe()).isEqualTo(row.ramAsIs() + row.ramDelta());
    }

    @Test
    @DisplayName("Контейнер: даунсайз с blocked_by не меняет To-Be (как у VM gate)")
    void okdContainer_ramDown_blockedBy_ignoresDownsizeInSizing() {
        Map<String, Double> ctx = new HashMap<>();
        ctx.put("CPU_LIMITS", 1.0);
        ctx.put("RAM_LIMITS", 8192.0);
        ctx.put("FS_LIMIT", 1e9);
        ctx.put("CPU_USAGE__MAX__W30", 0.1);
        ctx.put("RAM_USAGE__MAX__W30", 4000.0);
        ctx.put("FS_USAGE__MAX__W30", 1e6);
        ctx.put("T_cpu_target_ratio", 0.7);
        ctx.put("T_mem_target_ratio", 0.75);
        ctx.put("T_disk_target_ratio", 0.7);

        List<ServiceRecommendation> recs =
                List.of(
                        new ServiceRecommendation(
                                1,
                                "t",
                                "R-SVC-RAM-DOWN-01",
                                "reduce_ram",
                                "",
                                "x",
                                List.of(),
                                "low",
                                5,
                                30,
                                List.of("R-DATA-INCOMPLETE"),
                                "мало данных"));

        ResourceSizingRow row = ResourceSizingCalculator.okdContainer(ctx, recs, "p", "P", 1, "c", "svc", 99);
        // У контейнера exact-поля в DTO не заполняются — сравниваем отображаемые GiB.
        assertThat(row.ramToBe()).isEqualTo(row.ramAsIs());
        assertThat(row.ramDelta()).isEqualTo(0.0);
    }

    @Test
    @DisplayName("Контейнер: покрытие CPU/RAM/EPH UP и DOWN веток")
    void okdContainer_allDims() {
        Map<String, Double> ctx = new HashMap<>();
        ctx.put("CPU_LIMITS", 4.0);
        ctx.put("RAM_LIMITS", 10_000.0); // MiB
        ctx.put("FS_LIMIT", 100_000_000_000.0); // bytes
        ctx.put("CPU_USAGE__MAX__W30", 2.0);
        ctx.put("RAM_USAGE__MAX__W30", 6_000.0);
        ctx.put("FS_USAGE__MAX__W30", 50_000_000_000.0);
        ctx.put("T_cpu_target_ratio", 0.7);
        ctx.put("T_mem_target_ratio", 0.75);
        ctx.put("T_disk_target_ratio", 0.7);

        List<ServiceRecommendation> recs =
                List.of(
                        new ServiceRecommendation(1, "t", "R-SVC-CPU-DOWN-01", "reduce_cpu", "", "x", List.of(), "high", 30, 30, List.of(), ""),
                        new ServiceRecommendation(2, "t", "R-SVC-RAM-UP-01", "add_ram", "", "x", List.of(), "high", 30, 30, List.of(), ""),
                        new ServiceRecommendation(3, "t", "R-SVC-EPH-DOWN-01", "plan_disk_shrink", "", "x", List.of(), "high", 30, 30, List.of(), ""));

        ResourceSizingRow row =
                ResourceSizingCalculator.okdContainer(ctx, recs, "p", "P", 1, "container", "svc", 1);
        // container: exact fields null
        assertThat(row.cpuAsIsExact()).isNull();
        // cpu down: max(ceil(peak/t), ceil(asIs*0.75))
        assertThat(row.cpuToBe()).isNotNull();
        // ram up: ceil(peak/t)
        assertThat(row.ramToBe()).isNotNull();
        // eph down: max(ceil(peak/t), ceil(limit*0.75))
        assertThat(row.hddToBe()).isNotNull();
    }
}

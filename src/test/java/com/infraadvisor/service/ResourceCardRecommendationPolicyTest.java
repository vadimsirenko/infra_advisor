package com.infraadvisor.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ResourceCardRecommendationPolicyTest {

    private static ResourceSizingRow row(Double cpuD, Double ramD, Double hddD) {
        return new ResourceSizingRow(
                "p",
                "P",
                1,
                "t",
                "n",
                1.0,
                1.0,
                cpuD,
                1.0,
                1.0,
                ramD,
                1.0,
                1.0,
                hddD,
                "container",
                1,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    private static ServiceRecommendation rec(int id, String methodologyCode, String resultStatus) {
        return new ServiceRecommendation(
                id,
                "",
                methodologyCode,
                resultStatus,
                "",
                "",
                List.of(),
                "high",
                30,
                30,
                List.of(),
                "");
    }

    @Test
    @DisplayName("Нулевые дельты по сайзингу → рекомендации для карточки не отдаём")
    void stripsWhenNoSizingChange() {
        ResourceSizingRow sz = row(0.0, 0.0, 0.0);
        List<ServiceRecommendation> raw =
                List.of(rec(1, "R-SVC-CPU-UP-01", "add_cpu"), rec(2, "R-SVC-RAM-UP-01", "add_ram"));
        assertThat(ResourceCardRecommendationPolicy.hasMaterialSizingChange(sz)).isFalse();
        assertThat(ResourceCardRecommendationPolicy.effectiveRecommendations(sz, raw)).isEmpty();
        assertThat(ResourceCardRecommendationPolicy.effectiveHasIssues(sz, raw)).isFalse();
        assertThat(ResourceCardRecommendationPolicy.effectiveLoadScore(sz, raw, 1.5)).isZero();
    }

    @Test
    @DisplayName("Есть ненулевая дельта → список рекомендаций сохраняется")
    void keepsWhenCpuDeltaNonZero() {
        ResourceSizingRow sz = row(0.1, 0.0, 0.0);
        List<ServiceRecommendation> raw = List.of(rec(1, "R-SVC-CPU-UP-01", "add_cpu"));
        assertThat(ResourceCardRecommendationPolicy.effectiveRecommendations(sz, raw)).hasSize(1);
        assertThat(ResourceCardRecommendationPolicy.effectiveHasIssues(sz, raw)).isTrue();
        assertThat(ResourceCardRecommendationPolicy.effectiveLoadScore(sz, raw, 2.0)).isEqualTo(2.0);
    }

    @Test
    @DisplayName("Нет строки сайзинга → не фильтруем (обратная совместимость)")
    void noSizingLeavesRaw() {
        List<ServiceRecommendation> raw = List.of(rec(1, "R-SVC-CPU-UP-01", "add_cpu"));
        assertThat(ResourceCardRecommendationPolicy.effectiveRecommendations(null, raw)).hasSize(1);
    }

    @Test
    @DisplayName("Учитываем cpu_delta_exact, если отображаемая дельта округлена к нулю")
    void usesExactWhenPresent() {
        ResourceSizingRow sz =
                new ResourceSizingRow(
                        "p",
                        "P",
                        1,
                        "t",
                        "n",
                        0.0,
                        0.0,
                        0.0,
                        0.0,
                        0.0,
                        0.0,
                        0.0,
                        0.0,
                        0.0,
                        "vm",
                        1,
                        0.0,
                        0.0,
                        0.5,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null);
        List<ServiceRecommendation> raw = List.of(rec(1, "R-SVC-CPU-UP-01", "add_cpu"));
        assertThat(ResourceCardRecommendationPolicy.hasMaterialSizingChange(sz)).isTrue();
        assertThat(ResourceCardRecommendationPolicy.effectiveRecommendations(sz, raw)).hasSize(1);
    }

    @Test
    @DisplayName("Ненулевая только RAM-дельта → только рекомендации по RAM, не по CPU")
    void filtersCpuWhenCpuDeltaZeroButRamNonZero() {
        ResourceSizingRow sz = row(0.0, 0.5, 0.0);
        List<ServiceRecommendation> raw =
                List.of(rec(1, "R-SVC-CPU-UP-01", "add_cpu"), rec(2, "R-SVC-RAM-UP-01", "add_ram"));
        assertThat(ResourceCardRecommendationPolicy.effectiveRecommendations(sz, raw))
                .extracting(ServiceRecommendation::methodologyCode)
                .containsExactly("R-SVC-RAM-UP-01");
    }

    @Test
    @DisplayName("Правило без оси сайзинга: видно только если есть хотя бы одна ненулевая дельта")
    void unmappedOnlyWithSomeSizingChange() {
        ResourceSizingRow szAllZero = row(0.0, 0.0, 0.0);
        ResourceSizingRow szCpu = row(0.2, 0.0, 0.0);
        List<ServiceRecommendation> raw = List.of(rec(1, "R-K8S-04", "overload"));
        assertThat(ResourceCardRecommendationPolicy.effectiveRecommendations(szAllZero, raw)).isEmpty();
        assertThat(ResourceCardRecommendationPolicy.effectiveRecommendations(szCpu, raw)).hasSize(1);
    }

    /**
     * Регрессия VM nl-st-sop-ap1 (id=96): R-VM-RAM-UP-01 даёт add_ram, а сайзинг — отрицательная Δ RAM;
     * такую строку убираем с карточки, остаётся согласованный даунсайз диска.
     */
    @Test
    @DisplayName("VM: add_ram при отрицательной Δ RAM отфильтровывается; plan_disk_shrink при −Δ диска остаётся")
    void vm_ramUpContradictsNegativeRamDelta_diskDownAligned() {
        ResourceSizingRow sz =
                new ResourceSizingRow(
                        "ksdp",
                        "P",
                        2,
                        "VM",
                        "nl-st-sop-ap1",
                        8.0,
                        8.0,
                        0.0,
                        63.0,
                        41.0,
                        -22.0,
                        3.0,
                        1.0,
                        -2.0,
                        "vm",
                        96,
                        8.0,
                        8.0,
                        0.0,
                        62.860496520996094,
                        39.955078125,
                        -22.905418395996094,
                        2.990234375,
                        0.1181640625,
                        -2.8720703125);
        List<ServiceRecommendation> raw =
                List.of(
                        rec(11, "R-VM-RAM-UP-01", "add_ram"),
                        rec(14, "R-VM-DISK-DOWN-01", "plan_disk_shrink"));
        assertThat(ResourceCardRecommendationPolicy.effectiveRecommendations(sz, raw))
                .extracting(ServiceRecommendation::methodologyCode)
                .containsExactly("R-VM-DISK-DOWN-01");
    }

    @Test
    @DisplayName("reduce_ram при положительной Δ RAM отфильтровывается")
    void reduceRamContradictsPositiveDelta() {
        ResourceSizingRow sz = row(0.0, 5.0, 0.0);
        List<ServiceRecommendation> raw = List.of(rec(1, "R-VM-RAM-DOWN-01", "reduce_ram"));
        assertThat(ResourceCardRecommendationPolicy.effectiveRecommendations(sz, raw)).isEmpty();
    }
}

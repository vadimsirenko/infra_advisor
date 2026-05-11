package com.infraadvisor.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Согласованность строки сайзинга с политикой карточки: второй проход калькулятора по «эффективным»
 * рекомендациям (как в {@link AnalysisService#buildSizingRowFromSnapshot}).
 */
class ResourceSizingCardPolicyAlignmentTest {

    private static ServiceRecommendation rec(int id, String code, String status) {
        return new ServiceRecommendation(
                id,
                "",
                code,
                status,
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
    @DisplayName(
            "VM: R-VM-RAM-UP-01 даёт неотрицательную Δ RAM; выравнивание с политикой карточки не обнуляет RAM при согласованном add_ram")
    void ramUp01AlignedWithNonNegativeRamDelta() {
        Map<String, Double> ctx = new HashMap<>();
        ctx.put("VM_VCPU_COUNT", 8.0);
        ctx.put("VM_MEM_TOTAL", 64_000.0);
        ctx.put("VM_FS_SIZE", 3.0 * 1024.0);
        ctx.put("VM_MEM_USED__MAX__W30", 50_000.0);
        ctx.put("T_mem_target_ratio", 0.75);
        ctx.put("VM_FS_USED__MAX__W90", 1_000.0);
        ctx.put("T_disk_target_ratio", 0.7);

        List<ServiceRecommendation> raw =
                List.of(rec(11, "R-VM-RAM-UP-01", "add_ram"), rec(14, "R-VM-DISK-DOWN-01", "plan_disk_shrink"));

        ResourceSizingRow pre =
                ResourceSizingCalculator.virtualMachine(ctx, raw, "p", "P", 2, "vm", 96);
        assertThat(pre.ramDelta()).isGreaterThanOrEqualTo(0.0);

        List<ServiceRecommendation> eff =
                ResourceCardRecommendationPolicy.effectiveRecommendations(pre, raw, false);
        assertThat(eff)
                .extracting(ServiceRecommendation::methodologyCode)
                .containsExactlyInAnyOrder("R-VM-RAM-UP-01", "R-VM-DISK-DOWN-01");

        ResourceSizingRow post = ResourceSizingCalculator.virtualMachine(ctx, eff, "p", "P", 2, "vm", 96);
        assertThat(post.ramDelta()).isEqualTo(pre.ramDelta());
        assertThat(post.hddDelta()).isLessThan(0.0);
    }
}

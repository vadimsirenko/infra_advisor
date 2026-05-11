package com.infraadvisor.service.snapshot;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.dto.AnalyzeDtos.FormulaContextEntry;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import com.infraadvisor.dto.ResourceSnapshotDtos.RankedFiredRule;
import com.infraadvisor.dto.ResourceSnapshotDtos.WinnerRuleRow;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Порядок сработавших в ответе карточки: победители по осям — в начале списка. */
class AnalysisSnapshotServiceOrderTest {

    private static ServiceRecommendation rec(int ruleId, String code) {
        return new ServiceRecommendation(
                ruleId,
                "",
                code,
                "add_ram",
                "",
                "",
                List.<FormulaContextEntry>of(),
                "high",
                7,
                7,
                List.of(),
                "");
    }

    @Test
    void reorderFiredWithWinnersFirst_putsWinnersInAxisOrderAheadOfRest() {
        ServiceRecommendation rDisk = rec(1, "R-VM-DISK-UP-01");
        ServiceRecommendation rRam = rec(2, "R-VM-RAM-UP-01");
        ServiceRecommendation rCpu = rec(3, "R-VM-CPU-UP-01");
        List<RankedFiredRule> fired =
                List.of(
                        new RankedFiredRule(1, rDisk),
                        new RankedFiredRule(2, rRam),
                        new RankedFiredRule(3, rCpu));
        List<WinnerRuleRow> winners =
                List.of(
                        new WinnerRuleRow("ram", rRam),
                        new WinnerRuleRow("cpu", rCpu),
                        new WinnerRuleRow("disk", rDisk));

        List<RankedFiredRule> out = AnalysisSnapshotService.reorderFiredWithWinnersFirst(fired, winners);

        assertThat(out).hasSize(3);
        // cpu → ram → disk
        assertThat(out.get(0).recommendation().ruleId()).isEqualTo(3);
        assertThat(out.get(1).recommendation().ruleId()).isEqualTo(2);
        assertThat(out.get(2).recommendation().ruleId()).isEqualTo(1);
    }

    @Test
    void reorderFiredWithWinnersFirst_keepsOriginalOrderWhenNoWinners() {
        ServiceRecommendation a = rec(10, "R-VM-RAM-UP-01");
        ServiceRecommendation b = rec(11, "R-VM-CPU-UP-01");
        List<RankedFiredRule> fired = List.of(new RankedFiredRule(1, a), new RankedFiredRule(2, b));
        List<RankedFiredRule> out = AnalysisSnapshotService.reorderFiredWithWinnersFirst(fired, List.of());
        assertThat(out).containsExactlyElementsOf(fired);
    }
}

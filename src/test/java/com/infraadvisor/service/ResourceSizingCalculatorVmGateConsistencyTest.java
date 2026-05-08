package com.infraadvisor.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Тесты на консистентность: если правило (рекомендация) заблокировано gate-ами,
 * сайзинг не должен применять даунсайз-дельту.
 *
 * <p>Это важно для карточки ресурса: иначе слева будет «нельзя уменьшать», а справа — минус по RAM/CPU/Disk.
 */
class ResourceSizingCalculatorVmGateConsistencyTest {

    @Test
    @DisplayName("VM: даунсайз RAM не применяется, если blockedBy не пустой (gate)")
    void vmDownsizeBlockedByGateNotApplied() {
        Map<String, Double> ctx =
                Map.of(
                        "VM_VCPU_COUNT", 4.0,
                        "VM_MEM_TOTAL", 4096.0, // MiB
                        "VM_FS_SIZE", 10240.0, // MiB
                        "T_mem_target_ratio", 0.75,
                        "VM_MEM_USED__MAX__W30", 100.0,
                        "VM_MEM_TOTAL__MAX__W30", 4096.0);

        ServiceRecommendation downBlocked =
                new ServiceRecommendation(
                        1,
                        "ram down",
                        "R-VM-RAM-DOWN-01",
                        "reduce_ram",
                        "Можно снизить RAM",
                        "",
                        List.of(),
                        "high",
                        30,
                        30,
                        List.of("R-VM-GATE-STEAL"),
                        "gate блокирует даунсайз");

        var row =
                ResourceSizingCalculator.virtualMachine(
                        ctx,
                        List.of(downBlocked),
                        "p",
                        "prod",
                        1,
                        "vm",
                        96);

        assertThat(row.ramDelta())
                .as("Step: gate блокирует даунсайз → дельта RAM должна быть 0")
                .isEqualTo(0.0);
    }

    @Test
    @DisplayName("VM: апсайз RAM применяется (положительная дельта), если рекомендации add_ram")
    void vmUpsizeApplied() {
        Map<String, Double> ctx =
                Map.of(
                        "VM_VCPU_COUNT", 4.0,
                        "VM_MEM_TOTAL", 4096.0, // MiB
                        "VM_FS_SIZE", 10240.0, // MiB
                        "T_mem_target_ratio", 0.75,
                        "VM_MEM_USED__MAX__W30", 8000.0,
                        "VM_MEM_TOTAL__MAX__W30", 4096.0);

        ServiceRecommendation up =
                new ServiceRecommendation(
                        1,
                        "ram up",
                        "R-VM-RAM-UP-01",
                        "add_ram",
                        "Нужно увеличить RAM",
                        "",
                        List.of(),
                        "high",
                        30,
                        30,
                        List.of(),
                        "");

        var row =
                ResourceSizingCalculator.virtualMachine(
                        ctx,
                        List.of(up),
                        "p",
                        "prod",
                        1,
                        "vm",
                        96);

        assertThat(row.ramDelta())
                .as("Step: апсайз должен дать положительную дельту RAM (GiB)")
                .isGreaterThan(0.0);
    }
}


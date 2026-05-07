package com.infraadvisor.service;

import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Расчёт As-Is / To-Be / Delta по методологии v2 для таблицы «Управление ресурсами».
 *
 * <p>Берём фактические лимиты/размеры из контекста метрик (как в правилах) и целевые значения по
 * формулам из {@code METHODOLOGY.v2.md} для сработавших правил. Если даунсайз VM заблокирован gate —
 * дельту для соответствующего измерения не применяем.
 *
 * <p><b>Только VM и OKD namespace (не контейнеры):</b> в таблице «Управление ресурсами», Excel и в карточке
 * (кроме графиков) текущие лимиты CPU / RAM / storage показываем округлённо — до целых ядер и целых GiB.
 * Сначала считаем To-Be по методологии «как есть», затем дельту = To-Be − As-Is без округления лимитов; для
 * экрана и отчётов дельту ужимаем до целого в сторону нуля (см. {@link #deltaWholeTowardZero}), а итоговый To-Be
 * на экране = округлённый As-Is + эта дельта. Неокруглённые величины продублированы в полях {@code *Exact} в
 * {@link com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow}.
 */
public final class ResourceSizingCalculator {

    private static final Set<String> VM_DOWNSIZE_CODES =
            Set.of("R-VM-CPU-DOWN-01", "R-VM-RAM-DOWN-01", "R-VM-DISK-DOWN-01");

    private ResourceSizingCalculator() {}

    public static ResourceSizingRow okdContainer(
            Map<String, Double> ctx,
            List<ServiceRecommendation> recs,
            String productCode,
            String productName,
            Integer environmentId,
            String resourceTypeLabel,
            String resourceName,
            int containerId) {
        double cpuAsIs = d(ctx, "CPU_LIMITS");
        double ramAsIsMiB = d(ctx, "RAM_LIMITS");
        double fsLimitB = d(ctx, "FS_LIMIT");

        double cpuToBe = cpuAsIs;
        double ramToBeMiB = ramAsIsMiB;
        double fsToBeB = fsLimitB;

        Map<String, ServiceRecommendation> w = winners(recs);
        ServiceRecommendation c;
        if ((c = w.get("cpu")) != null) {
            cpuToBe = containerCpuToBe(c.methodologyCode(), ctx, cpuAsIs);
        }
        if ((c = w.get("ram")) != null) {
            ramToBeMiB = containerRamToBeMiB(c.methodologyCode(), ctx, ramAsIsMiB);
        }
        if ((c = w.get("disk")) != null) {
            fsToBeB = containerEphemeralToBeBytes(c.methodologyCode(), ctx, fsLimitB);
        }

        return row(
                productCode,
                productName,
                environmentId,
                resourceTypeLabel,
                resourceName,
                cpuAsIs,
                cpuToBe,
                ramAsIsMiB,
                ramToBeMiB,
                fsLimitB,
                fsToBeB,
                true,
                "container",
                containerId,
                false);
    }

    public static ResourceSizingRow virtualMachine(
            Map<String, Double> ctx,
            List<ServiceRecommendation> recs,
            String productCode,
            String productName,
            Integer environmentId,
            String resourceName,
            int virtualMachineId) {
        double cpuAsIs = d(ctx, "VM_VCPU_COUNT");
        double ramAsIsMiB = d(ctx, "VM_MEM_TOTAL");
        double diskAsIsMiB = d(ctx, "VM_FS_SIZE");

        double cpuToBe = cpuAsIs;
        double ramToBeMiB = ramAsIsMiB;
        double diskToBeMiB = diskAsIsMiB;

        Map<String, ServiceRecommendation> w = winners(recs);
        ServiceRecommendation c;
        if ((c = w.get("cpu")) != null && !blockedDownVm(c)) {
            cpuToBe = vmCpuToBe(c.methodologyCode(), ctx, cpuAsIs);
        }
        if ((c = w.get("ram")) != null && !blockedDownVm(c)) {
            ramToBeMiB = vmRamToBeMiB(c.methodologyCode(), ctx, ramAsIsMiB);
        }
        if ((c = w.get("disk")) != null && !blockedDownVm(c)) {
            diskToBeMiB = vmDiskToBeMiB(c.methodologyCode(), ctx, diskAsIsMiB);
        }

        return row(
                productCode,
                productName,
                environmentId,
                "VM",
                resourceName,
                cpuAsIs,
                cpuToBe,
                ramAsIsMiB,
                ramToBeMiB,
                diskAsIsMiB,
                diskToBeMiB,
                false,
                "vm",
                virtualMachineId,
                true);
    }

    public static ResourceSizingRow okdNamespace(
            Map<String, Double> ctx,
            List<ServiceRecommendation> recs,
            String productCode,
            String productName,
            Integer environmentId,
            String namespace,
            int okdId) {
        double cpuAsIs = d(ctx, "NS_QUOTA_CPU_HARD");
        double ramAsIsMiB = d(ctx, "NS_QUOTA_MEM_HARD");
        double storAsIsMiB = d(ctx, "NS_QUOTA_STOR_HARD");

        double cpuToBe = cpuAsIs;
        double ramToBeMiB = ramAsIsMiB;
        double storToBeMiB = storAsIsMiB;

        Map<String, ServiceRecommendation> w = winners(recs);
        ServiceRecommendation c;
        if ((c = w.get("cpu")) != null) {
            cpuToBe = nsCpuToBe(c.methodologyCode(), ctx, cpuAsIs);
        }
        if ((c = w.get("ram")) != null) {
            ramToBeMiB = nsRamToBeMiB(c.methodologyCode(), ctx, ramAsIsMiB);
        }
        if ((c = w.get("disk")) != null) {
            storToBeMiB = nsStorToBeMiB(c.methodologyCode(), ctx, storAsIsMiB);
        }

        return row(
                productCode,
                productName,
                environmentId,
                "OKD namespace",
                namespace,
                cpuAsIs,
                cpuToBe,
                ramAsIsMiB,
                ramToBeMiB,
                storAsIsMiB,
                storToBeMiB,
                false,
                "okd",
                okdId,
                true);
    }

    private static ResourceSizingRow row(
            String productCode,
            String productName,
            Integer environmentId,
            String resourceType,
            String resourceName,
            double cpuAsIs,
            double cpuToBe,
            double ramNativeAsIs,
            double ramNativeToBe,
            double diskNativeAsIs,
            double diskNativeToBe,
            boolean containerRamDiskUnits,
            String resourceCardType,
            Integer resourceCardId,
            boolean vmOrOkdNamespaceDisplayRounding) {
        double ramAsIsGiB;
        double ramToBeGiB;
        double diskAsIsGiB;
        double diskToBeGiB;
        if (containerRamDiskUnits) {
            ramAsIsGiB = mibToGib(ramNativeAsIs);
            ramToBeGiB = mibToGib(ramNativeToBe);
            diskAsIsGiB = bytesToGib(diskNativeAsIs);
            diskToBeGiB = bytesToGib(diskNativeToBe);
        } else {
            ramAsIsGiB = mibToGib(ramNativeAsIs);
            ramToBeGiB = mibToGib(ramNativeToBe);
            diskAsIsGiB = mibToGib(diskNativeAsIs);
            diskToBeGiB = mibToGib(diskNativeToBe);
        }
        double cpuDeltaExact = cpuToBe - cpuAsIs;
        double ramDeltaExact = ramToBeGiB - ramAsIsGiB;
        double diskDeltaExact = diskToBeGiB - diskAsIsGiB;

        if (vmOrOkdNamespaceDisplayRounding) {
            double cpuAsIsOut = Math.round(cpuAsIs);
            double ramAsIsOut = Math.round(ramAsIsGiB);
            double diskAsIsOut = Math.round(diskAsIsGiB);
            double cpuDeltaOut = deltaWholeCeil(cpuDeltaExact);
            double ramDeltaOut = deltaWholeCeil(ramDeltaExact);
            double diskDeltaOut = deltaWholeCeil(diskDeltaExact);
            double cpuToBeOut = cpuAsIsOut + cpuDeltaOut;
            double ramToBeOut = ramAsIsOut + ramDeltaOut;
            double diskToBeOut = diskAsIsOut + diskDeltaOut;
            return new ResourceSizingRow(
                    productCode,
                    productName,
                    environmentId,
                    resourceType,
                    resourceName,
                    cpuAsIsOut,
                    cpuToBeOut,
                    cpuDeltaOut,
                    ramAsIsOut,
                    ramToBeOut,
                    ramDeltaOut,
                    diskAsIsOut,
                    diskToBeOut,
                    diskDeltaOut,
                    resourceCardType,
                    resourceCardId,
                    cpuAsIs,
                    cpuToBe,
                    cpuDeltaExact,
                    ramAsIsGiB,
                    ramToBeGiB,
                    ramDeltaExact,
                    diskAsIsGiB,
                    diskToBeGiB,
                    diskDeltaExact);
        }

        return new ResourceSizingRow(
                productCode,
                productName,
                environmentId,
                resourceType,
                resourceName,
                r3(cpuAsIs),
                r3(cpuToBe),
                r3(cpuDeltaExact),
                r2(ramAsIsGiB),
                r2(ramToBeGiB),
                r2(ramDeltaExact),
                r2(diskAsIsGiB),
                r2(diskToBeGiB),
                r2(diskDeltaExact),
                resourceCardType,
                resourceCardId,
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

    /**
     * Дельту приводим к целому через {@code ceil}:
     * <ul>
     *   <li>{@code -3.51 → -3}</li>
     *   <li>{@code +3.51 → +4}</li>
     * </ul>
     * Так в карточке/Excel не получается «лишнего минуса» на уменьшении из-за округления.
     */
    private static double deltaWholeCeil(double delta) {
        if (!Double.isFinite(delta)) {
            return 0.0;
        }
        return Math.ceil(delta);
    }

    private static Map<String, ServiceRecommendation> winners(List<ServiceRecommendation> recs) {
        Map<String, ServiceRecommendation> out = new HashMap<>();
        List<ServiceRecommendation> sorted = recs.stream().sorted(Comparator.comparingInt(ServiceRecommendation::ruleId)).toList();
        for (ServiceRecommendation r : sorted) {
            String code = r.methodologyCode();
            if (code == null || code.isBlank()) {
                continue;
            }
            String dim = dimension(code);
            if (dim == null) {
                continue;
            }
            if (blockedDownVm(r)) {
                continue;
            }
            out.merge(dim, r, (a, b) -> a.ruleId() <= b.ruleId() ? a : b);
        }
        return out;
    }

    private static boolean blockedDownVm(ServiceRecommendation r) {
        if (r.methodologyCode() == null || !VM_DOWNSIZE_CODES.contains(r.methodologyCode())) {
            return false;
        }
        return r.blockedBy() != null && !r.blockedBy().isEmpty();
    }

    /** Измерение: cpu, ram, disk (включает ephemeral контейнера, диск VM и storage-квоту). */
    private static String dimension(String methodologyCode) {
        return switch (methodologyCode) {
            case "R-SVC-CPU-UP-01",
                    "R-SVC-CPU-DOWN-01",
                    "R-VM-CPU-UP-01",
                    "R-VM-CPU-DOWN-01",
                    "R-NS-CPU-UP-01",
                    "R-NS-CPU-DOWN-01" -> "cpu";
            case "R-SVC-RAM-UP-01",
                    "R-SVC-RAM-DOWN-01",
                    "R-VM-RAM-UP-01",
                    "R-VM-RAM-DOWN-01",
                    "R-NS-RAM-UP-01",
                    "R-NS-RAM-DOWN-01" -> "ram";
            case "R-SVC-EPH-UP-01",
                    "R-SVC-EPH-DOWN-01",
                    "R-VM-DISK-UP-01",
                    "R-VM-DISK-DOWN-01",
                    "R-NS-STOR-UP-01",
                    "R-NS-STOR-DOWN-01" -> "disk";
            default -> null;
        };
    }

    private static double containerCpuToBe(String code, Map<String, Double> ctx, double cpuAsIs) {
        double t = d(ctx, "T_cpu_target_ratio");
        if (t <= 0) {
            t = 0.7;
        }
        double peak = d(ctx, "CPU_USAGE__MAX__W30");
        return switch (code) {
            case "R-SVC-CPU-UP-01" -> ceilRatio(peak, t);
            case "R-SVC-CPU-DOWN-01" -> Math.max(ceilRatio(peak, t), Math.ceil(cpuAsIs * 0.75 - 1e-9));
            default -> cpuAsIs;
        };
    }

    private static double containerRamToBeMiB(String code, Map<String, Double> ctx, double ramAsIsMiB) {
        double t = d(ctx, "T_mem_target_ratio");
        if (t <= 0) {
            t = 0.75;
        }
        double peak = d(ctx, "RAM_USAGE__MAX__W30");
        return switch (code) {
            case "R-SVC-RAM-UP-01" -> ceilRatio(peak, t);
            case "R-SVC-RAM-DOWN-01" -> Math.max(ceilRatio(peak, t), Math.ceil(ramAsIsMiB * 0.85 - 1e-9));
            default -> ramAsIsMiB;
        };
    }

    private static double containerEphemeralToBeBytes(String code, Map<String, Double> ctx, double fsLimitB) {
        double t = d(ctx, "T_disk_target_ratio");
        if (t <= 0) {
            t = 0.7;
        }
        double peak = d(ctx, "FS_USAGE__MAX__W30");
        return switch (code) {
            case "R-SVC-EPH-UP-01" -> ceilRatio(peak, t);
            case "R-SVC-EPH-DOWN-01" -> Math.max(ceilRatio(peak, t), Math.ceil(fsLimitB * 0.75 - 1e-9));
            default -> fsLimitB;
        };
    }

    private static double vmCpuToBe(String code, Map<String, Double> ctx, double vcpuAsIs) {
        double t = d(ctx, "T_cpu_target_ratio");
        if (t <= 0) {
            t = 0.7;
        }
        double peak = d(ctx, "VM_CPU_CORES__MAX__W30");
        return switch (code) {
            case "R-VM-CPU-UP-01" -> ceilRatio(peak, t);
            case "R-VM-CPU-DOWN-01" -> Math.max(ceilRatio(peak, t), Math.ceil(vcpuAsIs * 0.75 - 1e-9));
            default -> vcpuAsIs;
        };
    }

    private static double vmRamToBeMiB(String code, Map<String, Double> ctx, double ramAsIsMiB) {
        double t = d(ctx, "T_mem_target_ratio");
        if (t <= 0) {
            t = 0.75;
        }
        double peak = d(ctx, "VM_MEM_USED__MAX__W30");
        if (peak <= 0 && "R-VM-RAM-UP-01".equals(code)) {
            double tot = d(ctx, "VM_MEM_TOTAL__MAX__W30");
            if (tot <= 0) {
                tot = d(ctx, "VM_MEM_TOTAL__MAX__W7");
            }
            double avail = d(ctx, "VM_MEM_AVAIL__MIN__W7");
            if (tot > 0) {
                peak = Math.max(0.0, tot - Math.max(0.0, avail));
            }
        }
        return switch (code) {
            case "R-VM-RAM-UP-01" -> ceilRatio(peak, t);
            case "R-VM-RAM-DOWN-01" -> Math.max(ceilRatio(peak, t), Math.ceil(ramAsIsMiB * 0.85 - 1e-9));
            default -> ramAsIsMiB;
        };
    }

    private static double vmDiskToBeMiB(String code, Map<String, Double> ctx, double diskAsIsMiB) {
        double t = d(ctx, "T_disk_target_ratio");
        if (t <= 0) {
            t = 0.7;
        }
        return switch (code) {
            case "R-VM-DISK-UP-01" -> {
                double fsPeak = d(ctx, "VM_FS_USED__MAX__W30");
                double fc = d(ctx, "VM_FS_USED_LIN90_FORECAST");
                double numer = fsPeak;
                if (fc > 0) {
                    numer = Math.max(numer, fc);
                }
                yield ceilRatio(numer, t);
            }
            case "R-VM-DISK-DOWN-01" -> ceilRatio(d(ctx, "VM_FS_USED__MAX__W90"), t);
            default -> diskAsIsMiB;
        };
    }

    private static double nsCpuToBe(String code, Map<String, Double> ctx, double hardCores) {
        double t = d(ctx, "T_cpu_target_ratio");
        if (t <= 0) {
            t = 0.7;
        }
        double used = d(ctx, "NS_QUOTA_CPU_USED__MAX__W30");
        return switch (code) {
            case "R-NS-CPU-UP-01" -> ceilRatio(used, t);
            case "R-NS-CPU-DOWN-01" -> Math.max(ceilRatio(used, t), Math.ceil(hardCores * 0.75 - 1e-9));
            default -> hardCores;
        };
    }

    private static double nsRamToBeMiB(String code, Map<String, Double> ctx, double hardMiB) {
        double t = d(ctx, "T_mem_target_ratio");
        if (t <= 0) {
            t = 0.75;
        }
        double used = d(ctx, "NS_QUOTA_MEM_USED__MAX__W30");
        return switch (code) {
            case "R-NS-RAM-UP-01" -> ceilRatio(used, t);
            case "R-NS-RAM-DOWN-01" -> Math.max(ceilRatio(used, t), Math.ceil(hardMiB * 0.85 - 1e-9));
            default -> hardMiB;
        };
    }

    private static double nsStorToBeMiB(String code, Map<String, Double> ctx, double hardMiB) {
        double t = d(ctx, "T_disk_target_ratio");
        if (t <= 0) {
            t = 0.7;
        }
        return switch (code) {
            case "R-NS-STOR-UP-01" -> ceilRatio(d(ctx, "NS_QUOTA_STOR_USED__MAX__W30"), t);
            case "R-NS-STOR-DOWN-01" -> ceilRatio(d(ctx, "NS_QUOTA_STOR_USED__MAX__W60"), t);
            default -> hardMiB;
        };
    }

    private static double d(Map<String, Double> ctx, String k) {
        Double v = ctx.get(k);
        return v == null || v.isNaN() || v.isInfinite() ? 0.0 : v;
    }

    private static double ceilRatio(double value, double ratio) {
        if (value <= 0 || ratio <= 0) {
            return 0.0;
        }
        return Math.ceil(value / ratio - 1e-9);
    }

    private static double mibToGib(double mib) {
        return mib / 1024.0;
    }

    private static double bytesToGib(double bytes) {
        return bytes / 1024.0 / 1024.0 / 1024.0;
    }

    private static double r2(double x) {
        return Math.round(x * 100.0) / 100.0;
    }

    private static double r3(double x) {
        return Math.round(x * 1000.0) / 1000.0;
    }
}

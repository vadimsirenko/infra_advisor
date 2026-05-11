package com.infraadvisor.service;

import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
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

    /** Даунсайз сервиса в OKD и квот namespace: те же blocked_by, что выставляет движок (напр. мало данных). */
    private static final Set<String> CONTAINER_AND_NS_DOWNSIZE_CODES =
            Set.of(
                    "R-SVC-CPU-DOWN-01",
                    "R-SVC-RAM-DOWN-01",
                    "R-SVC-EPH-DOWN-01",
                    "R-NS-CPU-DOWN-01",
                    "R-NS-RAM-DOWN-01",
                    "R-NS-STOR-DOWN-01");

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
        // Для контейнеров лимиты CPU/RAM/ephemeral могут "прыгать" в окне (рестарты/роллауты).
        // Для sizing берём максимум за окно, если он доступен в контексте, чтобы не занижать As-Is.
        double cpuAsIs = dFirst(ctx, "CPU_LIMITS__MAX__W30", "CPU_LIMITS");
        double ramAsIsMiB = dFirst(ctx, "RAM_LIMITS__MAX__W30", "RAM_LIMITS");
        double fsLimitB = dFirst(ctx, "FS_LIMIT__MAX__W30", "FS_LIMIT");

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
        if ((c = w.get("cpu")) != null && !blockedDownSizing(c)) {
            cpuToBe = vmCpuToBe(c.methodologyCode(), ctx, cpuAsIs);
        }
        if ((c = w.get("ram")) != null && !blockedDownSizing(c)) {
            ramToBeMiB = vmRamToBeMiB(c.methodologyCode(), ctx, ramAsIsMiB);
        }
        if ((c = w.get("disk")) != null && !blockedDownSizing(c)) {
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
            if (blockedDownSizing(r)) {
                continue;
            }
            out.merge(dim, r, ResourceSizingCalculator::pickSizingWinnerSameDimension);
        }
        return out;
    }

    /**
     * На одной оси при конфликте предпочитаем правило «увеличить/expand» (код *-UP-*), затем меньший {@code ruleId}.
     * Дополняет {@code dropContradictingSizingRecs} на случай, если даунсайз всё же попал в список.
     */
    private static ServiceRecommendation pickSizingWinnerSameDimension(ServiceRecommendation a, ServiceRecommendation b) {
        int ra = sizingPolarityRank(a.methodologyCode());
        int rb = sizingPolarityRank(b.methodologyCode());
        if (ra != rb) {
            return ra > rb ? a : b;
        }
        return a.ruleId() <= b.ruleId() ? a : b;
    }

    /** Выше ранг — предпочтительнее при merge на оси (UP > нейтрально > DOWN). */
    private static int sizingPolarityRank(String methodologyCode) {
        if (methodologyCode == null || methodologyCode.isBlank()) {
            return 1;
        }
        String c = methodologyCode.trim();
        if (c.contains("-UP-")) {
            return 2;
        }
        if (c.contains("-DOWN-")) {
            return 0;
        }
        return 1;
    }

    /**
     * Правило, по которому для оси выбирается To-Be в сайзинге (тот же выбор, что внутри {@link #winners}).
     *
     * <p>Нужен карточке ресурса: если Δ по оси ненулевая, а список «эффективных» рекомендаций отфильтровал все
     * правила этой оси только из-за рассинхрона статуса со знаком Δ (исторически R-VM-RAM-UP-01 до разделения MemAvail/swap),
     * всё равно показываем победителя — иначе справа цифры, слева пусто.
     */
    public static ServiceRecommendation sizingWinnerForAxis(List<ServiceRecommendation> recs, String axis) {
        if (recs == null || recs.isEmpty() || axis == null || axis.isBlank()) {
            return null;
        }
        String key = axis.trim().toLowerCase(Locale.ROOT);
        return winners(recs).get(key);
    }

    /** Победители по осям cpu/ram/disk (копия внутренней карты {@link #winners}). */
    public static Map<String, ServiceRecommendation> sizingWinnersMap(List<ServiceRecommendation> recs) {
        if (recs == null || recs.isEmpty()) {
            return Map.of();
        }
        return Map.copyOf(winners(recs));
    }

    /**
     * Даунсайз не применяем в sizing, если движок пометил рекомендацию {@code blocked_by} (gate VM, неполные
     * окна у контейнера и т.д.) — иначе слева видим «заблокировано», справа — уже пересчитанный To-Be.
     */
    private static boolean blockedDownSizing(ServiceRecommendation r) {
        String code = r.methodologyCode();
        if (code == null || code.isBlank()) {
            return false;
        }
        if (!VM_DOWNSIZE_CODES.contains(code) && !CONTAINER_AND_NS_DOWNSIZE_CODES.contains(code)) {
            return false;
        }
        return r.blockedBy() != null && !r.blockedBy().isEmpty();
    }

    /** Измерение: cpu, ram, disk (включает ephemeral контейнера, диск VM и storage-квоту). */
    private static String dimension(String methodologyCode) {
        return switch (methodologyCode) {
            case "R-SVC-CPU-UP-01",
                    "R-SVC-CPU-UP-02",
                    "R-SVC-CPU-DOWN-01",
                    "R-VM-CPU-UP-01",
                    "R-VM-CPU-UP-02",
                    "R-VM-CPU-DOWN-01",
                    "R-NS-CPU-UP-01",
                    "R-NS-CPU-DOWN-01" -> "cpu";
            case "R-SVC-RAM-UP-01",
                    "R-SVC-RAM-UP-02",
                    "R-SVC-RAM-DOWN-01",
                    "R-VM-RAM-UP-01",
                    "R-VM-RAM-UP-02",
                    "R-VM-RAM-DOWN-01",
                    "R-NS-RAM-UP-01",
                    "R-NS-RAM-DOWN-01" -> "ram";
            case "R-SVC-EPH-UP-01",
                    "R-SVC-EPH-DOWN-01",
                    "R-VM-DISK-UP-01",
                    "R-VM-DISK-UP-02",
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
            // Для контейнеров CPU лимит может быть дробным (например 0.2 core), поэтому НЕ округляем до целых.
            // Иначе "даунсайз" почти всегда упирается в 1 core и выглядит как апсайз (как в кейсе пользователя).
            case "R-SVC-CPU-UP-01", "R-SVC-CPU-UP-02" -> Math.max(ratio(peak, t), cpuAsIs);
            case "R-SVC-CPU-DOWN-01" -> Math.max(ratio(peak, t), cpuAsIs * 0.75);
            default -> cpuAsIs;
        };
    }

    private static double containerRamToBeMiB(String code, Map<String, Double> ctx, double ramAsIsMiB) {
        double t = d(ctx, "T_mem_target_ratio");
        if (t <= 0) {
            t = 0.75;
        }
        double peak = d(ctx, "RAM_USAGE__MAX__W30");
        double kRestart = d(ctx, "K_ram_restart_step");
        if (kRestart <= 0) {
            kRestart = 1.25;
        }
        return switch (code) {
            // Для контейнеров RAM лимиты обычно целочисленные MiB, но округление "вверх" мешает даунсайзу
            // и даёт скачки. Считаем без ceil, а округление остаётся только на выводе (см. row()).
            case "R-SVC-RAM-UP-01" -> Math.max(ratio(peak, t), ramAsIsMiB);
            case "R-SVC-RAM-UP-02" -> Math.max(ratio(peak, t), ramAsIsMiB * kRestart);
            case "R-SVC-RAM-DOWN-01" -> Math.max(ratio(peak, t), ramAsIsMiB * 0.85);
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
            case "R-SVC-EPH-UP-01" -> Math.max(ratio(peak, t), fsLimitB);
            case "R-SVC-EPH-DOWN-01" -> Math.max(ratio(peak, t), fsLimitB * 0.75);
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
            case "R-VM-CPU-UP-01", "R-VM-CPU-UP-02" -> Math.max(ceilRatio(peak, t), Math.ceil(vcpuAsIs - 1e-9));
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
        if (peak <= 0 && ("R-VM-RAM-UP-01".equals(code) || "R-VM-RAM-UP-02".equals(code))) {
            double tot = d(ctx, "VM_MEM_TOTAL__MAX__W30");
            if (tot <= 0) {
                tot = d(ctx, "VM_MEM_TOTAL__MAX__W7");
            }
            double avail = d(ctx, "VM_MEM_AVAIL__MIN__W7");
            if (tot > 0) {
                peak = Math.max(0.0, tot - Math.max(0.0, avail));
            }
        }
        double kSwapUp = d(ctx, "K_vm_ram_swap_up_min_ratio");
        if (kSwapUp <= 0) {
            kSwapUp = 1.05;
        }
        return switch (code) {
            // Не ниже текущей RAM: статус add_ram и отрицательная Δ по одной оси не должны сходиться.
            case "R-VM-RAM-UP-01" -> Math.max(ceilRatio(peak, t), ramAsIsMiB);
            case "R-VM-RAM-UP-02" -> Math.max(ceilRatio(peak, t), Math.ceil(ramAsIsMiB * kSwapUp - 1e-9));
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
            case "R-VM-DISK-UP-01" -> Math.max(
                    ceilRatio(d(ctx, "VM_FS_USED__MAX__W30"), t), Math.ceil(diskAsIsMiB - 1e-9));
            case "R-VM-DISK-UP-02" -> {
                double fc = d(ctx, "VM_FS_USED_LIN90_FORECAST");
                double fsPeak = d(ctx, "VM_FS_USED__MAX__W30");
                double numer = fc > 0 ? Math.max(fc, fsPeak) : fsPeak;
                yield Math.max(ceilRatio(numer, t), Math.ceil(diskAsIsMiB - 1e-9));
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
            case "R-NS-CPU-UP-01" -> Math.max(ceilRatio(used, t), Math.ceil(hardCores - 1e-9));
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
            case "R-NS-RAM-UP-01" -> Math.max(ceilRatio(used, t), Math.ceil(hardMiB - 1e-9));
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
            case "R-NS-STOR-UP-01" -> Math.max(
                    ceilRatio(d(ctx, "NS_QUOTA_STOR_USED__MAX__W30"), t), Math.ceil(hardMiB - 1e-9));
            case "R-NS-STOR-DOWN-01" -> ceilRatio(d(ctx, "NS_QUOTA_STOR_USED__MAX__W60"), t);
            default -> hardMiB;
        };
    }

    private static double d(Map<String, Double> ctx, String k) {
        Double v = ctx.get(k);
        return v == null || v.isNaN() || v.isInfinite() ? 0.0 : v;
    }

    private static double dFirst(Map<String, Double> ctx, String... keys) {
        if (keys == null) {
            return 0.0;
        }
        for (String k : keys) {
            if (k == null || k.isBlank()) {
                continue;
            }
            double v = d(ctx, k);
            if (Double.isFinite(v) && v > 0) {
                return v;
            }
        }
        return 0.0;
    }

    private static double ceilRatio(double value, double ratio) {
        if (value <= 0 || ratio <= 0) {
            return 0.0;
        }
        return Math.ceil(value / ratio - 1e-9);
    }

    private static double ratio(double value, double ratio) {
        if (value <= 0 || ratio <= 0) {
            return 0.0;
        }
        return value / ratio;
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

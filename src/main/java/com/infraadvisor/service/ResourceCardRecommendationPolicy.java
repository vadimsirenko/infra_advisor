package com.infraadvisor.service;

import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Что показывать на карточке ресурса как «рекомендации».
 *
 * <p>Срабатывание правила по CPU/RAM/диску показываем только если по строке сайзинга на этой оси
 * есть ненулевая дельта (иначе «увеличить CPU» при Δ CPU = 0 вводит в заблуждение). Дополнительно:
 * статус {@code add_*}/{@code expand_*} должен совпадать с положительной дельтой, а {@code reduce_*}
 * / {@code plan_disk_shrink} — с отрицательной; иначе левая колонка («увеличить RAM») расходится
 * с цифрами справа (типично для VM: сработало R-VM-RAM-UP-01, а To-Be по формуле ниже As-Is).
 *
 * <p>Правила без привязки к оси (код методологии вне набора сайзинга) показываем только если есть
 * изменение хотя бы по одной из трёх осей — иначе карточка без смысловых изменений ресурса.
 */
public final class ResourceCardRecommendationPolicy {

    private static final double EPS = 1e-9;

    private ResourceCardRecommendationPolicy() {}

    /** Есть ли ненулевое изменение хотя бы по одной оси (учитываем exact-поля, если заданы). */
    public static boolean hasMaterialSizingChange(ResourceSizingRow row) {
        if (row == null) {
            return false;
        }
        return nonZeroMag(pickDelta(row.cpuDelta(), row.cpuDeltaExact()))
                || nonZeroMag(pickDelta(row.ramDelta(), row.ramDeltaExact()))
                || nonZeroMag(pickDelta(row.hddDelta(), row.hddDeltaExact()));
    }

    /**
     * Ось сайзинга для кода методологии — как в {@link ResourceSizingCalculator} (без дублирования
     * логики победителей, только классификация).
     */
    public static String sizingDimensionForMethodology(String methodologyCode) {
        if (methodologyCode == null || methodologyCode.isBlank()) {
            return null;
        }
        return switch (methodologyCode.trim()) {
            case "R-SVC-CPU-UP-01",
                    "R-SVC-CPU-DOWN-01",
                    "R-VM-CPU-UP-01",
                    "R-VM-CPU-DOWN-01",
                    "R-NS-CPU-UP-01",
                    "R-NS-CPU-DOWN-01" -> "cpu";
            case "R-SVC-RAM-UP-01",
                    "R-SVC-RAM-UP-02",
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

    private static double pickDelta(Double display, Double exact) {
        if (exact != null && Double.isFinite(exact)) {
            return exact;
        }
        if (display != null && Double.isFinite(display)) {
            return display;
        }
        return 0.0;
    }

    private static boolean nonZeroMag(double v) {
        return Math.abs(v) >= EPS;
    }

    private static boolean deltaNonZeroForDimension(ResourceSizingRow sizing, String dim) {
        return nonZeroMag(deltaForAxis(sizing, dim));
    }

    private static double deltaForAxis(ResourceSizingRow sizing, String axis) {
        return switch (axis) {
            case "cpu" -> pickDelta(sizing.cpuDelta(), sizing.cpuDeltaExact());
            case "ram" -> pickDelta(sizing.ramDelta(), sizing.ramDeltaExact());
            case "disk" -> pickDelta(sizing.hddDelta(), sizing.hddDeltaExact());
            default -> 0.0;
        };
    }

    /**
     * Направление изменения в статусе правила совпадает со знаком дельты по сайзингу на этой оси.
     */
    static boolean statusConsistentWithAxisDelta(ServiceRecommendation r, double axisDelta) {
        if (!nonZeroMag(axisDelta)) {
            return true;
        }
        String st =
                r.resultStatus() == null
                        ? ""
                        : r.resultStatus().trim().toLowerCase(Locale.ROOT);
        if (st.isEmpty()) {
            return true;
        }
        if (UPSIZE_STATUSES.contains(st)) {
            return axisDelta > EPS;
        }
        if (DOWNSIZE_STATUSES.contains(st)) {
            return axisDelta < -EPS;
        }
        return true;
    }

    private static final Set<String> UPSIZE_STATUSES =
            Set.of("add_cpu", "add_ram", "expand_disk");

    private static final Set<String> DOWNSIZE_STATUSES =
            Set.of("reduce_cpu", "reduce_ram", "plan_disk_shrink");

    /**
     * Список рекомендаций для UI и API: по каждой оси — только если дельта на этой оси ненулевая.
     *
     * <p>Если {@code sizing == null}, исходный список не трогаем (нет основания фильтровать).
     */
    public static List<ServiceRecommendation> effectiveRecommendations(
            ResourceSizingRow sizing, List<ServiceRecommendation> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        if (sizing == null) {
            return List.copyOf(raw);
        }
        List<ServiceRecommendation> out = new ArrayList<>();
        for (ServiceRecommendation r : raw) {
            String axis = sizingDimensionForMethodology(r.methodologyCode());
            if (axis == null) {
                if (hasMaterialSizingChange(sizing)) {
                    out.add(r);
                }
            } else if (deltaNonZeroForDimension(sizing, axis)) {
                double dAxis = deltaForAxis(sizing, axis);
                if (statusConsistentWithAxisDelta(r, dAxis)) {
                    out.add(r);
                }
            }
        }
        return List.copyOf(out);
    }

    public static double effectiveLoadScore(
            ResourceSizingRow sizing, List<ServiceRecommendation> raw, double loadScore) {
        return effectiveRecommendations(sizing, raw).isEmpty() ? 0.0 : loadScore;
    }

    public static boolean effectiveHasIssues(ResourceSizingRow sizing, List<ServiceRecommendation> raw) {
        return !effectiveRecommendations(sizing, raw).isEmpty();
    }
}

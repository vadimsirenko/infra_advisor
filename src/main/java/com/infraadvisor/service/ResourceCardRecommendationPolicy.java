package com.infraadvisor.service;

import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Что показывать на карточке ресурса как «рекомендации».
 *
 * <p>Срабатывание правила по CPU/RAM/диску показываем только если по строке сайзинга на этой оси
 * есть ненулевая дельта (иначе «увеличить CPU» при Δ CPU = 0 вводит в заблуждение). Дополнительно:
 * статус {@code add_*}/{@code expand_*} должен совпадать с положительной дельтой, а {@code reduce_*}
 * / {@code plan_disk_shrink} — с отрицательной; иначе правило по оси отбрасываем как вводящее в заблуждение.
 *
 * <p>Если по оси при этом всё же есть ненулевая дельта в строке сайзинга, а в списке не осталось ни одного
 * правила этой оси (редкий рассинхрон статуса и Δ), добавляем то же правило-победитель,
 * что использует {@link ResourceSizingCalculator} — чтобы на карточке не было «Δ справа без правила слева».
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

    /** Ненулевая дельта по одной оси cpu / ram / disk (для записи победителей в снэпшот). */
    public static boolean hasNonZeroAxisDelta(ResourceSizingRow sizing, String axis) {
        if (sizing == null || axis == null || axis.isBlank()) {
            return false;
        }
        return deltaNonZeroForDimension(sizing, axis.trim().toLowerCase(Locale.ROOT));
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
     *
     * @param appendBareAxisWinners для UI/API карточки: если по оси есть Δ, а после фильтра не осталось правил
     *     этой оси, добавляем победителя сайзинга (см. {@link #appendSizingWinnersForBareAxes}). Для согласования
     *     строки сайзинга внутри {@link AnalysisService} передаём {@code false}, иначе второй проход снова
     *     подтянет «несогласованное» правило и Δ не сойдётся.
     */
    public static List<ServiceRecommendation> effectiveRecommendations(
            ResourceSizingRow sizing, List<ServiceRecommendation> raw) {
        return effectiveRecommendations(sizing, raw, true);
    }

    public static List<ServiceRecommendation> effectiveRecommendations(
            ResourceSizingRow sizing, List<ServiceRecommendation> raw, boolean appendBareAxisWinners) {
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
        if (appendBareAxisWinners) {
            appendSizingWinnersForBareAxes(sizing, raw, out);
        }
        return List.copyOf(out);
    }

    /**
     * Для каждой оси с ненулевой дельтой в сайзинге гарантируем хотя бы одно правило этой оси в списке карточки,
     * если в сыром наборе был победитель калькулятора, но он отфильтрован только проверкой статуса/Δ.
     */
    private static void appendSizingWinnersForBareAxes(
            ResourceSizingRow sizing, List<ServiceRecommendation> raw, List<ServiceRecommendation> out) {
        if (sizing == null || raw == null || raw.isEmpty()) {
            return;
        }
        for (String axis : List.of("cpu", "ram", "disk")) {
            if (!deltaNonZeroForDimension(sizing, axis)) {
                continue;
            }
            boolean haveAxis =
                    out.stream()
                            .map(ServiceRecommendation::methodologyCode)
                            .map(ResourceCardRecommendationPolicy::sizingDimensionForMethodology)
                            .filter(Objects::nonNull)
                            .anyMatch(axis::equals);
            if (haveAxis) {
                continue;
            }
            ServiceRecommendation w = ResourceSizingCalculator.sizingWinnerForAxis(raw, axis);
            if (w != null && out.stream().noneMatch(r -> r.ruleId() == w.ruleId())) {
                out.add(w);
            }
        }
    }

    public static double effectiveLoadScore(
            ResourceSizingRow sizing, List<ServiceRecommendation> raw, double loadScore) {
        return effectiveRecommendations(sizing, raw).isEmpty() ? 0.0 : loadScore;
    }

    public static boolean effectiveHasIssues(ResourceSizingRow sizing, List<ServiceRecommendation> raw) {
        return !effectiveRecommendations(sizing, raw).isEmpty();
    }
}

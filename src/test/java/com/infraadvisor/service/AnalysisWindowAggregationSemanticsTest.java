package com.infraadvisor.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Поведение свёртки значений за окно анализа совпадает с SQL в {@link com.infraadvisor.service.analysis.AnalysisMetricsAggregationLoader}
 * ({@code loadAggregated} / {@code loadAggregatedForCollectTarget}): все попавшие в окно точки
 * участвуют в одном MIN / MAX / AVG; для политики {@code last} берётся значение с наибольшим
 * {@code ts} (не «последний календарный день» и не предварительная агрегация по суткам).
 *
 * <p>В таблице {@code metrics} первичный ключ ({@code metric_date}, {@code collect_target_id},
 * {@code metric_id}) не позволяет хранить несколько строк за один день для одной метрики —
 * интеграционные тесты обычно кладут одну точку на день. Этот класс явно описывает математику на
 * «сырых» точках, если бы их в окне было несколько (например, при будущем изменении схемы или при
 * ручных вставках).
 */
class AnalysisWindowAggregationSemanticsTest {

    private record Sample(double value, Instant ts) {}

    /**
     * Зеркалит ветку {@code CASE aggregation} в SQL (min / avg / last / иначе max).
     */
    private static Double collapse(List<Sample> points, String aggregation) {
        if (points == null || points.isEmpty()) {
            return null;
        }
        String agg =
                aggregation == null || aggregation.isBlank()
                        ? "max"
                        : aggregation.toLowerCase(Locale.ROOT);
        return switch (agg) {
            case "min" -> points.stream().mapToDouble(Sample::value).min().orElseThrow();
            case "avg" -> points.stream().mapToDouble(Sample::value).average().orElseThrow();
            case "last" ->
                    points.stream()
                            .max(Comparator.comparing(Sample::ts))
                            .map(Sample::value)
                            .orElseThrow();
            default -> points.stream().mapToDouble(Sample::value).max().orElseThrow();
        };
    }

    @Test
    @DisplayName("max/min/avg/last: все точки окна участвуют в одной свёртке (в т.ч. «внутри суток»)")
    void policiesCombineAllPointsInWindow() {
        Instant t1 = Instant.parse("2026-04-01T01:00:00Z");
        Instant t2 = Instant.parse("2026-04-01T08:00:00Z");
        Instant t3 = Instant.parse("2026-04-01T18:00:00Z");
        List<Sample> pts = List.of(new Sample(1.0, t1), new Sample(10.0, t2), new Sample(3.0, t3));

        assertThat(collapse(pts, "max")).isEqualTo(10.0);
        assertThat(collapse(pts, "min")).isEqualTo(1.0);
        assertThat(collapse(pts, "avg")).isEqualTo((1.0 + 10.0 + 3.0) / 3.0);
        assertThat(collapse(pts, "last")).isEqualTo(3.0);
    }

    @Test
    @DisplayName("last: выбирается значение с максимальным ts, а не максимальное value")
    void lastPolicyUsesLatestTimestampNotLargestValue() {
        Instant t1 = Instant.parse("2026-04-01T01:00:00Z");
        Instant t2 = Instant.parse("2026-04-01T12:00:00Z");
        Instant t3 = Instant.parse("2026-04-01T23:00:00Z");
        List<Sample> pts = List.of(new Sample(100.0, t1), new Sample(1.0, t3), new Sample(50.0, t2));
        assertThat(collapse(pts, "last")).isEqualTo(1.0);
    }

    @Test
    @DisplayName("пустой список точек → null (в SQL метрика не попадает в контекст)")
    void emptyPointsYieldNull() {
        assertThat(collapse(List.of(), "max")).isNull();
    }

    @Test
    @DisplayName("null/пустая строка aggregation → max, как COALESCE(mc.aggregation, 'max') в SQL")
    void blankAggregationFallsBackToMax() {
        List<Sample> pts =
                List.of(
                        new Sample(1.0, Instant.parse("2026-04-01T00:00:00Z")),
                        new Sample(9.0, Instant.parse("2026-04-01T01:00:00Z")));
        assertThat(collapse(pts, null)).isEqualTo(9.0);
        assertThat(collapse(pts, "")).isEqualTo(9.0);
        assertThat(collapse(pts, "   ")).isEqualTo(9.0);
    }

    @Test
    @DisplayName("неизвестная политика → ветка ELSE в SQL (как max)")
    void unknownAggregationBehavesLikeMax() {
        List<Sample> pts =
                List.of(
                        new Sample(2.0, Instant.parse("2026-04-01T00:00:00Z")),
                        new Sample(11.0, Instant.parse("2026-04-01T01:00:00Z")));
        assertThat(collapse(pts, "unknown_policy")).isEqualTo(11.0);
    }
}

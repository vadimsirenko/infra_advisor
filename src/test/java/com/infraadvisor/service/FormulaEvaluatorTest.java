package com.infraadvisor.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

public class FormulaEvaluatorTest {

    @Test
    @DisplayName("Supports and/or/not, comparisons, parentheses")
    void supportsAndOrNotAndComparisons() {
        var ctx = Map.of("A", 2.0, "B", 1.0);

        assertThat(FormulaEvaluator.evaluate("A > B and B == 1", ctx).fired()).isTrue();
        assertThat(FormulaEvaluator.evaluate("A < B or B == 1", ctx).fired()).isTrue();
        assertThat(FormulaEvaluator.evaluate("not (A < B)", ctx).fired()).isTrue();
        assertThat(FormulaEvaluator.evaluate("(A - 2) == 0", ctx).fired()).isTrue();
        assertThat(FormulaEvaluator.evaluate("A != B and A >= 2 and B <= 1", ctx).fired()).isTrue();
    }

    @Test
    @DisplayName("Supports functions abs/round/min/max and validates argument counts")
    void supportsFunctions_absRoundMinMax() {
        var ctx = Map.of("X", -2.4);

        assertThat(FormulaEvaluator.evaluate("abs(X) == 2.4", ctx).fired()).isTrue();
        assertThat(FormulaEvaluator.evaluate("round(2.4) == 2", ctx).fired()).isTrue();
        assertThat(FormulaEvaluator.evaluate("min(3,2,1) == 1", ctx).fired()).isTrue();
        assertThat(FormulaEvaluator.evaluate("max(3,2,1) == 3", ctx).fired()).isTrue();

        assertThat(FormulaEvaluator.evaluate("abs(1,2)", ctx).error()).contains("abs expects 1 arg");
        assertThat(FormulaEvaluator.evaluate("min()", ctx).error()).contains("min expects args");
    }

    @Test
    @DisplayName("Division by zero returns error and does not fire")
    void divisionByZeroReturnsError() {
        var r = FormulaEvaluator.evaluate("1 / 0 > 0", Map.of());
        assertThat(r.fired()).isFalse();
        assertThat(r.error()).contains("Division by zero");
    }

    @Test
    @DisplayName("Unknown metric returns Metric not available")
    void unknownMetricReturnsError() {
        var r = FormulaEvaluator.evaluate("UNKNOWN > 0", Map.of());
        assertThat(r.fired()).isFalse();
        assertThat(r.error()).contains("Metric not available: UNKNOWN");
    }

    @Test
    @DisplayName("Arithmetic precedence, parentheses and modulo")
    void arithmeticPrecedenceAndModulo() {
        var ctx = Map.of("A", 2.0, "B", 3.0, "C", 4.0);
        assertThat(FormulaEvaluator.evaluate("A + B * C == 14", ctx).fired()).isTrue();
        assertThat(FormulaEvaluator.evaluate("(A + B) * C == 20", ctx).fired()).isTrue();
        assertThat(FormulaEvaluator.evaluate("10 % 3 == 1", Map.of()).fired()).isTrue();
    }
}


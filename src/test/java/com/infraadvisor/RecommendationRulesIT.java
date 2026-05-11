package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.service.FormulaEvaluator;
import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Контракт: в БД есть коды методики и ключевые составные формулы ведут себя предсказуемо на границах.
 *
 * <p>Полный перебор всех enabled-правил с окнами max_wN выполняется через интеграцию /analyze* и отдельные
 * сценарии данных; здесь — стабильные проверки каталога и формульного движка.
 */
public class RecommendationRulesIT extends PostgresIntegrationTestBase {

    @Autowired private JdbcTemplate jdbc;

    @Test
    @DisplayName("Все включённые правила имеют methodology_code (METHODOLOGY v2)")
    void enabledRulesHaveMethodologyCode() {
        Integer missing =
                jdbc.queryForObject(
                        """
                        SELECT count(*)::int FROM recommendation_rule
                        WHERE enabled = true AND (methodology_code IS NULL OR btrim(methodology_code) = '')
                        """,
                        Integer.class);
        assertThat(missing).as("Каждое активное правило должно иметь код R-* из методики").isZero();
    }

    @Test
    @DisplayName("R-SVC-CPU-UP-01 / R-SVC-CPU-UP-02: раздельные формулы (утилизация vs throttling)")
    void svcCpuUpSplitUtilizationAndThrottle() {
        String fUtil = "CPU_LIMITS > 0 and CPU_USAGE__MAX__W30 / CPU_LIMITS__MAX__W30 > T_cpu_high";
        String fThr = "CPU_LIMITS > 0 and CPU_THROTTLE__MAX__W30 > T_throttle_rate";
        assertThat(
                        FormulaEvaluator.evaluate(
                                        fUtil,
                                        Map.of(
                                                "CPU_LIMITS", 1.0,
                                                "CPU_USAGE__MAX__W30", 0.86,
                                                "CPU_LIMITS__MAX__W30", 1.0,
                                                "T_cpu_high", 0.85))
                                .fired())
                .isTrue();
        assertThat(
                        FormulaEvaluator.evaluate(
                                        fThr,
                                        Map.of(
                                                "CPU_LIMITS", 1.0,
                                                "CPU_THROTTLE__MAX__W30", 0.06,
                                                "T_throttle_rate", 0.05))
                                .fired())
                .isTrue();
        assertThat(
                        FormulaEvaluator.evaluate(
                                        fUtil,
                                        Map.of(
                                                "CPU_LIMITS", 1.0,
                                                "CPU_USAGE__MAX__W30", 0.5,
                                                "CPU_LIMITS__MAX__W30", 1.0,
                                                "T_cpu_high", 0.85))
                                .fired())
                .isFalse();
        assertThat(
                        FormulaEvaluator.evaluate(
                                        fThr,
                                        Map.of(
                                                "CPU_LIMITS", 1.0,
                                                "CPU_THROTTLE__MAX__W30", 0.04,
                                                "T_throttle_rate", 0.05))
                                .fired())
                .isFalse();
    }

    @Test
    @DisplayName("VmRuleContextEnricher: ступени min MemAvailable по объёму RAM")
    void memAvailTiers() {
        assertThat(com.infraadvisor.service.analysis.VmRuleContextEnricher.memAvailFloorForTotalRam(4096))
                .isEqualTo(1024);
        assertThat(com.infraadvisor.service.analysis.VmRuleContextEnricher.memAvailFloorForTotalRam(16384))
                .isEqualTo(2048);
    }
}

package com.infraadvisor.service.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class VmRuleContextEnricherTest {

    @Test
    @DisplayName("diskRegression: равномерный рост +10 за шаг, прогноз через 90 дней от последней точки")
    void linearGrowthForecast() {
        List<Double> y = List.of(10.0, 20.0, 30.0, 40.0, 50.0, 60.0, 70.0, 80.0, 90.0, 100.0);
        VmRuleContextEnricher.DiskRegression dr = VmRuleContextEnricher.diskRegression(y, 90);
        assertThat(dr.slope()).isEqualTo(10.0);
        assertThat(dr.forecastY()).isEqualTo(1000.0);
    }

    @Test
    @DisplayName("diskRegression: одна точка — без прогноза")
    void tooFewPoints() {
        VmRuleContextEnricher.DiskRegression dr = VmRuleContextEnricher.diskRegression(List.of(5.0), 90);
        assertThat(dr.forecastY()).isEqualTo(-1.0);
    }
}

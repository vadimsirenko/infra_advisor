package com.infraadvisor.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class InfraDtosMetricCoeffTest {

    @Test
    void metricCoeffForCreate_nullMeansOne() {
        assertThat(InfraDtos.metricCoeffForCreate(null)).isEqualTo(1);
    }

    @Test
    void metricCoeffForCreate_rejectsBelowOne() {
        assertThatThrownBy(() -> InfraDtos.metricCoeffForCreate(0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void requireMetricCoeffAtLeastOne_acceptsLarge() {
        assertThat(InfraDtos.requireMetricCoeffAtLeastOne(1024 * 1024)).isEqualTo(1024 * 1024);
    }
}

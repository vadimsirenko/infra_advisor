package com.infraadvisor.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

/**
 * Проверка контракта: resource-management/table теперь может ставить снапшоты в очередь,
 * значит транзакция не должна быть readOnly=true.
 */
class AnalysisServiceResourceManagementTxnTest {

    @Test
    @DisplayName("resourceManagement: @Transactional должен быть без readOnly=true")
    void resourceManagementIsNotReadOnly() throws Exception {
        Method m = AnalysisService.class.getDeclaredMethod("resourceManagement", com.infraadvisor.dto.AnalyzeDtos.ResourceManagementRequest.class);
        Transactional tx = m.getAnnotation(Transactional.class);
        assertThat(tx).as("Step: метод должен быть помечен @Transactional").isNotNull();
        assertThat(tx.readOnly()).as("Step: readOnly должен быть false, т.к. есть enqueue").isFalse();
    }
}


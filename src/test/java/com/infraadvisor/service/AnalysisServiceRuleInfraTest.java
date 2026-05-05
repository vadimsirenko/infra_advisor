package com.infraadvisor.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.domain.InfraTypeCodes;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AnalysisServiceRuleInfraTest {

    @Test
    @DisplayName("ruleInfraMatchesService: okd rule применяется к okd_container сервису (backward compatibility)")
    void okdRuleMatchesOkdContainerService() {
        assertThat(AnalysisService.ruleInfraMatchesService(InfraTypeCodes.OKD, InfraTypeCodes.OKD_CONTAINER))
                .as("Step: okd правила должны работать для сервисов okd_container")
                .isTrue();
    }

    @Test
    @DisplayName("ruleInfraMatchesService: okd_container rule совпадает с okd_container service")
    void okdContainerRuleMatchesOkdContainer() {
        assertThat(
                        AnalysisService.ruleInfraMatchesService(
                                InfraTypeCodes.OKD_CONTAINER, InfraTypeCodes.OKD_CONTAINER))
                .as("Step: точное совпадение infra_type должно возвращать true")
                .isTrue();
    }

    @Test
    @DisplayName("ruleInfraMatchesService: vm rule не применяется к okd_container service")
    void vmRuleDoesNotMatchOkdContainer() {
        assertThat(AnalysisService.ruleInfraMatchesService(InfraTypeCodes.VM, InfraTypeCodes.OKD_CONTAINER))
                .as("Step: разные infra_type (vm vs okd_container) не должны матчиться")
                .isFalse();
    }

    @Test
    @DisplayName("ruleInfraMatchesService: okd_container rule не применяется к okd (namespace) resource")
    void okdContainerRuleDoesNotMatchNamespaceOkdResource() {
        assertThat(AnalysisService.ruleInfraMatchesService(InfraTypeCodes.OKD_CONTAINER, InfraTypeCodes.OKD))
                .as("Step: okd_container правила не применяются к okd namespace ресурсам")
                .isFalse();
    }
}

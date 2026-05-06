package com.infraadvisor.controller;

import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Без полного Spring-контекста: проверяем, что контроллер по-прежнему отдаёт маршрут после распила.
 */
class DomainMetaWebControllerTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new DomainMetaWebController(jdbc)).build();
    }

    @Test
    @DisplayName("GET /api/version отдаёт 200 и номер версии из VersionResponse")
    void apiVersion_ok() throws Exception {
        mockMvc.perform(get("/api/version"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
    }
}

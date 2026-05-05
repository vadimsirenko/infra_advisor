package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Дымовой тест: после Flyway и fill_data_tests.sql ключевые таблицы непустые. */
public class SqlScriptsSmokeIT extends PostgresIntegrationTestBase {

    @Autowired private JdbcTemplate jdbc;

    @Test
    @DisplayName("DB initialized with all scripts: key tables exist and seeds are non-empty")
    void dbInitializedWithAllScripts() {
        Integer envs = jdbc.queryForObject("SELECT COUNT(*) FROM environment", Integer.class);
        Integer metrics = jdbc.queryForObject("SELECT COUNT(*) FROM metric_catalog", Integer.class);
        Integer rules = jdbc.queryForObject("SELECT COUNT(*) FROM recommendation_rule WHERE enabled = true", Integer.class);
        Integer products = jdbc.queryForObject("SELECT COUNT(*) FROM product", Integer.class);
        Integer okd = jdbc.queryForObject("SELECT COUNT(*) FROM okd", Integer.class);
        Integer vms = jdbc.queryForObject("SELECT COUNT(*) FROM virtual_machine", Integer.class);
        Integer targets = jdbc.queryForObject("SELECT COUNT(*) FROM collect_target", Integer.class);

        assertThat(envs).isGreaterThanOrEqualTo(1);
        assertThat(metrics).isGreaterThanOrEqualTo(1);
        assertThat(rules).isGreaterThanOrEqualTo(1);
        assertThat(products).isGreaterThanOrEqualTo(1);
        assertThat(okd).isGreaterThanOrEqualTo(1);
        assertThat(vms).isGreaterThanOrEqualTo(1);
        assertThat(targets).isGreaterThanOrEqualTo(1);
    }
}


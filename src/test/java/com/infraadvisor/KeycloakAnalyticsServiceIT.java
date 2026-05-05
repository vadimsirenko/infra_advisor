package com.infraadvisor;

import static org.assertj.core.api.Assertions.assertThat;

import com.infraadvisor.dto.ApiDtos.KeycloakPivotResponse;
import com.infraadvisor.dto.ApiDtos.KeycloakUsersSummaryResponse;
import com.infraadvisor.service.KeycloakAnalyticsService;
import com.infraadvisor.testsupport.PostgresIntegrationTestBase;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

public class KeycloakAnalyticsServiceIT extends PostgresIntegrationTestBase {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private KeycloakAnalyticsService keycloakAnalyticsService;

    @Test
    @DisplayName("Keycloak pivot: builds dates and rows from app_metrics (no real Keycloak)")
    void pivotBuildsDatesAndRows() {
        int productId = jdbc.queryForObject("SELECT id FROM product WHERE code='SNP' LIMIT 1", Integer.class);
        int envId = jdbc.queryForObject("SELECT id FROM environment WHERE code='dev' LIMIT 1", Integer.class);
        int metricId = jdbc.queryForObject("SELECT id FROM metric_catalog WHERE code='KC_LOGIN' LIMIT 1", Integer.class);

        LocalDate from = LocalDate.now().minusDays(2);
        LocalDate to = LocalDate.now();

        // ensure a stable dataset for this test window
        jdbc.update(
                "DELETE FROM app_metrics WHERE product_id=? AND environment_id=? AND metric_id=? AND activity_date BETWEEN ? AND ?",
                productId,
                envId,
                metricId,
                java.sql.Date.valueOf(from),
                java.sql.Date.valueOf(to));

        jdbc.update(
                """
                INSERT INTO app_metrics(product_id, environment_id, metric_id, activity_date, url, login, value)
                VALUES(?,?,?,?,?,?,?)
                """,
                productId,
                envId,
                metricId,
                java.sql.Date.valueOf(from),
                "/auth",
                "user1",
                1.0);
        jdbc.update(
                """
                INSERT INTO app_metrics(product_id, environment_id, metric_id, activity_date, url, login, value)
                VALUES(?,?,?,?,?,?,?)
                """,
                productId,
                envId,
                metricId,
                java.sql.Date.valueOf(to),
                "/auth",
                "user1",
                1.0);

        KeycloakPivotResponse out = keycloakAnalyticsService.getPivot(from, to, "login", null, envId, false);
        assertThat(out.dates()).isNotNull();
        assertThat(out.rows()).isNotNull();
        assertThat(out.users()).isNotNull();

        List<String> dates = out.dates();
        assertThat(dates).contains(from.toString(), to.toString());

        var rows = out.rows();
        assertThat(rows).isNotEmpty();
        assertThat(rows.get(0).productId()).isGreaterThan(0);
        assertThat(rows.get(0).url()).isNotNull();
        assertThat(rows.get(0).dailyValues()).isNotNull().isNotEmpty();
        assertThat(rows.get(0).dailyValues().stream().anyMatch(v -> v.date().equals(from.toString()) && v.value() > 0))
                .isTrue();
    }

    @Test
    @DisplayName("Keycloak usersSummary returns distinct logins for period/url")
    void usersSummaryReturnsDistinctLogins() {
        int productId = jdbc.queryForObject("SELECT id FROM product WHERE code='SNP' LIMIT 1", Integer.class);
        int envId = jdbc.queryForObject("SELECT id FROM environment WHERE code='dev' LIMIT 1", Integer.class);
        int metricId = jdbc.queryForObject("SELECT id FROM metric_catalog WHERE code='KC_LOGIN' LIMIT 1", Integer.class);

        LocalDate from = LocalDate.now().minusDays(3);
        LocalDate to = LocalDate.now();

        jdbc.update(
                "DELETE FROM app_metrics WHERE product_id=? AND environment_id=? AND metric_id=? AND activity_date BETWEEN ? AND ?",
                productId,
                envId,
                metricId,
                java.sql.Date.valueOf(from),
                java.sql.Date.valueOf(to));

        // duplicates by day/login are OK; summary uses DISTINCT.
        jdbc.update(
                "INSERT INTO app_metrics(product_id, environment_id, metric_id, activity_date, url, login, value) VALUES(?,?,?,?,?,?,?)",
                productId,
                envId,
                metricId,
                java.sql.Date.valueOf(from),
                "/auth",
                "u1",
                1.0);
        jdbc.update(
                "INSERT INTO app_metrics(product_id, environment_id, metric_id, activity_date, url, login, value) VALUES(?,?,?,?,?,?,?)",
                productId,
                envId,
                metricId,
                java.sql.Date.valueOf(from.plusDays(1)),
                "/auth",
                "u2",
                1.0);
        jdbc.update(
                "INSERT INTO app_metrics(product_id, environment_id, metric_id, activity_date, url, login, value) VALUES(?,?,?,?,?,?,?)",
                productId,
                envId,
                metricId,
                java.sql.Date.valueOf(from.plusDays(2)),
                "/auth",
                "u1",
                1.0);

        KeycloakUsersSummaryResponse out = keycloakAnalyticsService.usersSummary(from, to, "login", envId);
        var rows = out.rows();
        assertThat(rows).isNotEmpty();

        List<String> users = rows.get(0).users();
        assertThat(users).contains("u1", "u2");
        assertThat(users).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("Keycloak pivot: режим breakdown=true возвращает список пользователей (ось users)")
    void pivotWithBreakdownListsDistinctLogins() {
        int productId = jdbc.queryForObject("SELECT id FROM product WHERE code='SNP' LIMIT 1", Integer.class);
        int envId = jdbc.queryForObject("SELECT id FROM environment WHERE code='dev' LIMIT 1", Integer.class);
        int metricId = jdbc.queryForObject("SELECT id FROM metric_catalog WHERE code='KC_LOGIN' LIMIT 1", Integer.class);

        LocalDate from = LocalDate.now().minusDays(1);
        LocalDate to = LocalDate.now();

        jdbc.update(
                "DELETE FROM app_metrics WHERE product_id=? AND environment_id=? AND metric_id=? AND activity_date BETWEEN ? AND ?",
                productId,
                envId,
                metricId,
                java.sql.Date.valueOf(from),
                java.sql.Date.valueOf(to));

        jdbc.update(
                """
                INSERT INTO app_metrics(product_id, environment_id, metric_id, activity_date, url, login, value)
                VALUES(?,?,?,?,?,?,?)
                """,
                productId,
                envId,
                metricId,
                java.sql.Date.valueOf(from),
                "/realm",
                "breakdown-user",
                1.0);

        KeycloakPivotResponse out = keycloakAnalyticsService.getPivot(from, to, "login", null, envId, true);
        assertThat(out.users()).isNotNull();
        assertThat(out.users()).contains("breakdown-user");
    }
}


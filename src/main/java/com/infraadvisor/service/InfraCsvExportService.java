package com.infraadvisor.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Экспорт инфраструктуры (OKD и VM) в CSV через функцию Postgres.
 *
 * <p>Зачем так: быстрее (один SQL вместо сборки на Java/JS), и формат строго совпадает с импортом.
 */
@Service
public class InfraCsvExportService {

    private final JdbcTemplate jdbc;

    public InfraCsvExportService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public String exportCsv() {
        return jdbc.queryForObject("SELECT infra_export_csv()", String.class);
    }
}


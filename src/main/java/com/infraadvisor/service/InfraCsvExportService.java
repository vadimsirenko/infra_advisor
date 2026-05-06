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

    private final DbFunctionsGateway db;

    public InfraCsvExportService(DbFunctionsGateway db) {
        this.db = db;
    }

    public String exportCsv() {
        return db.exportInfraCsv();
    }
}


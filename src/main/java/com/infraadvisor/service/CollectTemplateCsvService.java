package com.infraadvisor.service;

import com.infraadvisor.dto.InfraDtos.CollectTemplateCsvImportResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Экспорт/импорт кастомных шаблонов сбора метрик для переносов между БД.
 *
 * <p>Реализация сделана через функции Postgres:
 * {@code ia_collect_templates_export_csv()} и {@code ia_collect_templates_import_csv(text)}.
 *
 * <p>Важно: переносим {@code request_data} целиком (в т.ч. {@code response_parse}), иначе при импорте
 * потеряется часть конфигурации.
 */
@Service
public class CollectTemplateCsvService {

    private final DbFunctionsGateway db;

    public CollectTemplateCsvService(DbFunctionsGateway db) {
        this.db = db;
    }

    public String exportCsv() {
        return db.exportCollectTemplatesCsv();
    }

    @Transactional
    public CollectTemplateCsvImportResult importCsv(String csvText) {
        return db.importCollectTemplatesCsv(csvText);
    }
}


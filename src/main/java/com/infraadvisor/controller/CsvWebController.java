package com.infraadvisor.controller;

import com.infraadvisor.dto.InfraDtos.CollectTemplateCsvImportBody;
import com.infraadvisor.dto.InfraDtos.CollectTemplateCsvImportResult;
import com.infraadvisor.service.CollectTemplateCsvService;
import com.infraadvisor.service.InfraCsvExportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Экспорт/импорт CSV.
 *
 * <p>Вынесено в отдельный контроллер (раньше логика была в монолитном {@code InfraWebController}).
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "CSV", description = "Экспорт/импорт CSV для переносов между БД.")
public class CsvWebController {

    private final CollectTemplateCsvService collectTemplateCsvService;
    private final InfraCsvExportService infraCsvExportService;

    @Operation(summary = "Экспорт кастомных шаблонов сбора (request_data) в CSV для переноса")
    @GetMapping(value = "/collect-config/templates/export", produces = "text/csv; charset=utf-8")
    public String exportCollectTemplatesCsv() {
        return collectTemplateCsvService.exportCsv();
    }

    @Operation(summary = "Импорт кастомных шаблонов сбора (request_data) из CSV (upsert)")
    @PostMapping("/collect-config/templates/import")
    public CollectTemplateCsvImportResult importCollectTemplatesCsv(@RequestBody CollectTemplateCsvImportBody body) {
        String csv = body != null ? body.csv() : null;
        return collectTemplateCsvService.importCsv(csv);
    }

    @Operation(summary = "Экспорт инфраструктуры (OKD и VM) в CSV для переноса/импорта")
    @GetMapping(value = "/infra/export", produces = "text/csv; charset=utf-8")
    public String exportInfraCsv() {
        return infraCsvExportService.exportCsv();
    }
}


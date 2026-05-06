package com.infraadvisor.controller;

import com.infraadvisor.dto.InfraCsvImportDtos;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.service.infracsv.InfraCsvImportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Импорт инфраструктуры из CSV (продукты, контуры, OKD, VM).
 *
 * <p>Вынесено из бывшего {@code InfraWebController}.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Импорт инфраструктуры", description = "Загрузка CSV для OKD и VM.")
public class InfraImportWebController {

    private final InfraCsvImportService infraCsvImportService;

    @Operation(summary = "Импорт OKD и VM из CSV (разделитель «;», пять колонок до Name)")
    @OpenApiDoc.Ok200
    @PostMapping(value = "/infra/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public InfraCsvImportDtos.InfraCsvImportResponse importInfraCsv(@RequestParam("file") MultipartFile file)
            throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Загрузите непустой CSV-файл в поле file");
        }
        String raw = new String(file.getBytes(), StandardCharsets.UTF_8);
        return infraCsvImportService.importUtf8(raw);
    }
}

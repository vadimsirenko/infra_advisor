package com.infraadvisor.controller;

import com.infraadvisor.dto.AnalyzeDtos.AnalyzeRequest;
import com.infraadvisor.dto.AnalyzeDtos.ResourceAnalysisPreviewResult;
import com.infraadvisor.dto.AnalyzeDtos.ResourceAnalysisResult;
import com.infraadvisor.dto.AnalyzeDtos.ResourceManagementRequest;
import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceAnalysisResult;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.service.AnalysisService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Запуск анализа метрик и ресурсов по уже настроенным правилам.
 *
 * <p>CRUD правил — в {@link RecommendationRuleWebController}.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Анализ и правила", description = "Эндпоинты POST /analyze* и таблица управления ресурсами.")
public class AnalyzeWebController {

    private final AnalysisService analysisService;

    @Operation(summary = "Анализ сервисов по метрикам и правилам")
    @OpenApiDoc.AnalyzeOrReport
    @PostMapping("/analyze")
    public List<ServiceAnalysisResult> analyze(@RequestBody AnalyzeRequest req) {
        return analysisService.analyze(req);
    }

    @Operation(summary = "Анализ ресурса (namespace OKD или VM)")
    @OpenApiDoc.AnalyzeOrReport
    @PostMapping("/analyze-resource")
    public ResourceAnalysisResult analyzeResource(@RequestBody AnalyzeRequest req) {
        return analysisService.analyzeResource(req);
    }

    @Operation(summary = "Предпросмотр анализа VM/OKD без записи в снапшот (другой период в карточке)")
    @OpenApiDoc.AnalyzeOrReport
    @PostMapping("/analyze-resource-preview")
    public ResourceAnalysisPreviewResult analyzeResourcePreview(@RequestBody AnalyzeRequest req) {
        return analysisService.previewResourceAnalysis(req);
    }

    @Operation(summary = "Таблица As-Is / To-Be по ресурсам (управление ресурсами)")
    @OpenApiDoc.AnalyzeOrReport
    @PostMapping("/resource-management/table")
    public List<ResourceSizingRow> resourceManagementTable(@RequestBody ResourceManagementRequest req) {
        return analysisService.resourceManagement(req);
    }
}

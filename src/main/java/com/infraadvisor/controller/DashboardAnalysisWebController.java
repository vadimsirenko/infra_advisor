package com.infraadvisor.controller;

import com.infraadvisor.dto.AnalyzeDtos.DashboardAnalysisCard;
import com.infraadvisor.dto.AnalyzeDtos.DashboardAnalysisRunRequest;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.service.DashboardAnalysisService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Дашборд: сводка по снапшотам (VM/OKD) и анализу контейнеров за окно по умолчанию. */
@RestController
@RequiredArgsConstructor
@Tag(name = "Дашборд", description = "Запуск сводки рекомендаций по продукту и контуру.")
public class DashboardAnalysisWebController {

    private final DashboardAnalysisService dashboardAnalysisService;

    @Operation(summary = "Сводка дашборда (снапшоты + контейнеры)")
    @OpenApiDoc.AnalyzeOrReport
    @PostMapping("/dashboard/analysis-run")
    public List<DashboardAnalysisCard> analysisRun(@RequestBody DashboardAnalysisRunRequest req) {
        return dashboardAnalysisService.run(req);
    }
}

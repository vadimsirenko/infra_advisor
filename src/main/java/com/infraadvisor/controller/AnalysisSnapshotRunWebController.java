package com.infraadvisor.controller;

import com.infraadvisor.dto.AnalysisSnapshotRunDtos.AnalysisSnapshotRunRequest;
import com.infraadvisor.dto.AnalysisSnapshotRunDtos.AnalysisSnapshotRunResponse;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.service.CollectorAnalysisRunService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Ручной запуск пересчёта снапшотов анализа (очередь analysis_run). */
@RestController
@RequiredArgsConstructor
@Tag(name = "Анализ (снапшоты)", description = "Ручной запуск пересчёта снапшотов анализа для VM, OKD и контейнеров OKD.")
public class AnalysisSnapshotRunWebController {

    private final CollectorAnalysisRunService collectorAnalysisRunService;

    @Operation(summary = "Поставить пересчёт анализа в очередь (VM / OKD / контейнер OKD)")
    @OpenApiDoc.Mutate200
    @PostMapping("/collector/analysis/run")
    public AnalysisSnapshotRunResponse run(@RequestBody AnalysisSnapshotRunRequest req) {
        return collectorAnalysisRunService.enqueue(req);
    }
}


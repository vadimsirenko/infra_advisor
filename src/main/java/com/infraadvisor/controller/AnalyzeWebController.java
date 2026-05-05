package com.infraadvisor.controller;

import com.infraadvisor.domain.RecommendationRule;
import com.infraadvisor.dto.AnalyzeDtos.AnalyzeRequest;
import com.infraadvisor.dto.AnalyzeDtos.ResourceAnalysisResult;
import com.infraadvisor.dto.AnalyzeDtos.ResourceManagementRequest;
import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceAnalysisResult;
import com.infraadvisor.dto.OpsDtos;
import com.infraadvisor.dto.OpsDtos.RecommendationRuleCreateRequest;
import com.infraadvisor.dto.OpsDtos.RecommendationRulePatchBody;
import com.infraadvisor.dto.OpsDtos.RecommendationRuleRow;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.repository.RecommendationRuleRepository;
import com.infraadvisor.service.AnalysisService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Анализ метрик и CRUD правил рекомендаций — вынесено из «толстого» {@link OpsWebController} без смены URL.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Анализ и правила", description = "Правила рекомендаций и эндпоинты POST /analyze*.")
public class AnalyzeWebController {

    private final RecommendationRuleRepository recommendationRuleRepository;
    private final AnalysisService analysisService;

    @Operation(summary = "Список правил рекомендаций")
    @OpenApiDoc.Ok200
    @GetMapping("/recommendation-rules")
    public List<RecommendationRuleRow> listRules() {
        return recommendationRuleRepository.findAllOrdered().stream()
                .map(OpsDtos::fromRule)
                .collect(Collectors.toList());
    }

    @Operation(summary = "Создать правило рекомендации")
    @OpenApiDoc.Mutate200
    @PostMapping("/recommendation-rules")
    public RecommendationRuleRow createRule(@RequestBody RecommendationRuleCreateRequest req) {
        if (req.name() == null || req.name().isBlank()) {
            throw new IllegalArgumentException("Поле name обязательно");
        }
        if (req.infraType() == null || req.infraType().isBlank()) {
            throw new IllegalArgumentException("Поле infra_type обязательно");
        }
        if (req.resultStatus() == null || req.resultStatus().isBlank()) {
            throw new IllegalArgumentException("Поле result_status обязательно");
        }
        RecommendationRule r = new RecommendationRule();
        r.setName(req.name().trim());
        r.setInfraType(req.infraType().trim());
        r.setResultStatus(req.resultStatus().trim());
        r.setFormula(req.formula());
        r.setDescription(req.description());
        r.setPriority(req.priority() != null ? req.priority() : 100);
        r.setEnabled(req.enabled() == null || req.enabled());
        r.setMethodologyCode(
                req.methodologyCode() != null && !req.methodologyCode().isBlank()
                        ? req.methodologyCode().trim()
                        : null);
        return OpsDtos.fromRule(recommendationRuleRepository.save(r));
    }

    @Operation(summary = "Обновить правило рекомендации (частично)")
    @OpenApiDoc.Mutate200
    @PutMapping("/recommendation-rules/{id}")
    public RecommendationRuleRow updateRule(@PathVariable int id, @RequestBody RecommendationRulePatchBody body) {
        RecommendationRule ex =
                recommendationRuleRepository.findById(id).orElseThrow(() -> new NotFoundException("rule"));
        OpsDtos.applyRecommendationRulePatch(ex, body);
        return OpsDtos.fromRule(recommendationRuleRepository.save(ex));
    }

    @Operation(summary = "Удалить правило рекомендации")
    @OpenApiDoc.Delete204
    @DeleteMapping("/recommendation-rules/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRule(@PathVariable int id) {
        recommendationRuleRepository.deleteById(id);
    }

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

    @Operation(summary = "Таблица As-Is / To-Be по ресурсам (управление ресурсами)")
    @OpenApiDoc.AnalyzeOrReport
    @PostMapping("/resource-management/table")
    public List<ResourceSizingRow> resourceManagementTable(@RequestBody ResourceManagementRequest req) {
        return analysisService.resourceManagement(req);
    }
}

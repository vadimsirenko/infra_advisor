package com.infraadvisor.controller;

import com.infraadvisor.domain.RecommendationRule;
import com.infraadvisor.dto.OpsDtos;
import com.infraadvisor.dto.OpsDtos.RecommendationRuleCreateRequest;
import com.infraadvisor.dto.OpsDtos.RecommendationRulePatchBody;
import com.infraadvisor.dto.OpsDtos.RecommendationRuleRow;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.repository.RecommendationRuleRepository;
import com.infraadvisor.service.TagLinkService;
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
 * CRUD правил рекомендаций (формулы для анализа).
 *
 * <p>Вынесено из {@link AnalyzeWebController}, чтобы отделить настройку правил от запуска анализа.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Анализ и правила", description = "Правила рекомендаций (CRUD).")
public class RecommendationRuleWebController {

    private final RecommendationRuleRepository recommendationRuleRepository;
    private final TagLinkService tagLinkService;

    @Operation(summary = "Список правил рекомендаций")
    @OpenApiDoc.Ok200
    @GetMapping("/recommendation-rules")
    public List<RecommendationRuleRow> listRules() {
        return recommendationRuleRepository.findAllOrdered().stream()
                .map(r -> OpsDtos.fromRule(r, tagLinkService.ruleTags(r.getId())))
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
        RecommendationRule saved = recommendationRuleRepository.save(r);
        return OpsDtos.fromRule(saved, tagLinkService.ruleTags(saved.getId()));
    }

    @Operation(summary = "Обновить правило рекомендации (частично)")
    @OpenApiDoc.Mutate200
    @PutMapping("/recommendation-rules/{id}")
    public RecommendationRuleRow updateRule(@PathVariable int id, @RequestBody RecommendationRulePatchBody body) {
        RecommendationRule ex =
                recommendationRuleRepository.findById(id).orElseThrow(() -> new NotFoundException("rule"));
        OpsDtos.applyRecommendationRulePatch(ex, body);
        RecommendationRule saved = recommendationRuleRepository.save(ex);
        return OpsDtos.fromRule(saved, tagLinkService.ruleTags(saved.getId()));
    }

    @Operation(summary = "Удалить правило рекомендации")
    @OpenApiDoc.Delete204
    @DeleteMapping("/recommendation-rules/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRule(@PathVariable int id) {
        recommendationRuleRepository.deleteById(id);
    }
}

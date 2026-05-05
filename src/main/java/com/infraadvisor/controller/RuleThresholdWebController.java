package com.infraadvisor.controller;

import com.infraadvisor.dto.OpsDtos;
import com.infraadvisor.dto.OpsDtos.RuleThresholdPatchBody;
import com.infraadvisor.dto.OpsDtos.RuleThresholdRow;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.repository.RuleThresholdRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@Tag(name = "Пороги правил", description = "Редактируемые пороги (переменные) для формул правил рекомендаций.")
public class RuleThresholdWebController {

    private final RuleThresholdRepository ruleThresholdRepository;

    @Operation(summary = "Список порогов для правил")
    @OpenApiDoc.Ok200
    @GetMapping({"/rule-thresholds", "/rule-thresholds/"})
    public List<RuleThresholdRow> list() {
        return ruleThresholdRepository.findAllOrdered().stream()
                .map(OpsDtos::fromThreshold)
                .collect(Collectors.toList());
    }

    @Operation(summary = "Обновить порог (частично)")
    @OpenApiDoc.Mutate200
    @PutMapping("/rule-thresholds/{code}")
    public RuleThresholdRow patch(@PathVariable String code, @RequestBody RuleThresholdPatchBody body) {
        var ex =
                ruleThresholdRepository
                        .findById(code)
                        .orElseThrow(() -> new NotFoundException("rule_threshold"));
        OpsDtos.applyRuleThresholdPatch(ex, body);
        return OpsDtos.fromThreshold(ruleThresholdRepository.save(ex));
    }
}


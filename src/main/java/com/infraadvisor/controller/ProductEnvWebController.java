package com.infraadvisor.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.domain.Okd;
import com.infraadvisor.domain.ProductEnvironment;
import com.infraadvisor.dto.DomainDtos;
import com.infraadvisor.dto.DomainDtos.PecInsertPrepare;
import com.infraadvisor.dto.DomainDtos.PecMetricTemplateBody;
import com.infraadvisor.dto.DomainDtos.ProductEnvironmentCreateBody;
import com.infraadvisor.dto.DomainDtos.ProductEnvironmentPatchBody;
import com.infraadvisor.dto.DomainDtos.ProductEnvironmentRow;
import com.infraadvisor.dto.InfraDtos.PecMetricConfigRow;
import com.infraadvisor.dto.InfraDtos.PecMetricStatusRow;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.repository.ProductEnvironmentRepository;
import com.infraadvisor.service.PecRelationService;
import com.infraadvisor.service.ProductEnvMetricService;
import com.infraadvisor.util.RequestParamInt;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Связки продукт–контур (PEC) и настройки метрик на PEC.
 *
 * <p>Вынесено из бывшего монолитного {@code DomainWebController}.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Домен", description = "Связки продукт–контур (PEC) и метрики на PEC.")
public class ProductEnvWebController {

    private final ProductEnvironmentRepository productEnvironmentRepository;
    private final ProductEnvMetricService productEnvMetricService;
    private final ObjectMapper objectMapper;
    private final PecRelationService pecRelationService;

    @Operation(summary = "Список связок продукт–контур (PEC)")
    @OpenApiDoc.ListWithLimit
    @GetMapping("/product-env-config")
    public List<ProductEnvironmentRow> listPec(
            @RequestParam(required = false) String productId,
            @RequestParam(required = false, name = "product_id") String productIdSnake,
            @RequestParam(required = false) String environmentId,
            @RequestParam(required = false, name = "environment_id") String environmentIdSnake,
            @RequestParam(defaultValue = "500") int limit) {
        if (limit < 1 || limit > 5000) {
            throw new IllegalArgumentException("limit должен быть от 1 до 5000");
        }
        Integer pid = RequestParamInt.optionalInt(productId, productIdSnake);
        Integer eid = RequestParamInt.optionalInt(environmentId, environmentIdSnake);
        List<ProductEnvironment> rows;
        if (pid != null && eid != null) {
            rows = productEnvironmentRepository.findByApplicationIdAndContourTypeId(pid, eid);
        } else if (pid != null) {
            rows = productEnvironmentRepository.findByApplicationId(pid);
        } else if (eid != null) {
            rows = productEnvironmentRepository.findByContourTypeId(eid);
        } else {
            rows =
                    productEnvironmentRepository
                            .findAll(PageRequest.of(0, limit, Sort.by("id")))
                            .getContent();
        }
        return rows.stream().map(DomainDtos::fromPec).collect(Collectors.toList());
    }

    @Operation(summary = "PEC по идентификатору")
    @OpenApiDoc.GetById
    @GetMapping("/product-env-config/{id}")
    public ProductEnvironmentRow getPec(@PathVariable int id) {
        return DomainDtos.fromPec(
                productEnvironmentRepository.findById(id).orElseThrow(() -> new NotFoundException("pec")));
    }

    @Operation(summary = "Создать PEC (продукт + контур + OKD/VM при необходимости)")
    @OpenApiDoc.Mutate200
    @PostMapping("/product-env-config")
    public ProductEnvironmentRow createPec(@RequestBody ProductEnvironmentCreateBody body) {
        PecInsertPrepare prep = DomainDtos.preparePecInsert(body, objectMapper);
        ProductEnvironment saved = productEnvironmentRepository.save(prep.entity());
        Okd fullOkd = prep.okdForSync();
        if (fullOkd != null && fullOkd.pods() != null && !fullOkd.pods().isEmpty()) {
            saved = pecRelationService.syncOkdPods(saved.getId(), fullOkd);
        }
        pecRelationService.ensureCollectConfigsForPec(saved.getId());
        return DomainDtos.fromPec(saved);
    }

    @Operation(summary = "Обновить PEC (частично, в т.ч. okd с pods)")
    @OpenApiDoc.Mutate200
    @PutMapping("/product-env-config/{id}")
    public ProductEnvironmentRow updatePec(@PathVariable int id, @RequestBody ProductEnvironmentPatchBody body) {
        ProductEnvironment ex =
                productEnvironmentRepository.findById(id).orElseThrow(() -> new NotFoundException("pec"));
        Okd fullOkd = DomainDtos.applyProductEnvironmentPatch(ex, body, objectMapper);
        ProductEnvironment saved = productEnvironmentRepository.save(ex);
        if (fullOkd != null && fullOkd.pods() != null && !fullOkd.pods().isEmpty()) {
            saved = pecRelationService.syncOkdPods(saved.getId(), fullOkd);
        }
        pecRelationService.ensureCollectConfigsForPec(saved.getId());
        return DomainDtos.fromPec(saved);
    }

    @Operation(summary = "Удалить PEC")
    @OpenApiDoc.Delete204
    @DeleteMapping("/product-env-config/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deletePec(@PathVariable int id) {
        productEnvironmentRepository.deleteById(id);
    }

    @Operation(summary = "Метрики PEC для UI (статус и шаблоны)")
    @OpenApiDoc.Ok200
    @GetMapping("/product-env-config/{id}/metrics")
    public List<PecMetricStatusRow> pecMetrics(@PathVariable int id) {
        return productEnvMetricService.metricsWithStatus(id);
    }

    @Operation(summary = "Включить или выключить метрику на PEC")
    @OpenApiDoc.Mutate200
    @PatchMapping("/product-env-config/{cid}/metrics/{mid}/toggle")
    public PecMetricConfigRow pecToggle(
            @PathVariable int cid, @PathVariable int mid, @RequestParam boolean enabled) {
        var saved = productEnvMetricService.toggle(cid, mid, enabled);
        return new PecMetricConfigRow(
                saved.getId(),
                saved.getProductEnvironmentId(),
                saved.getMetricId(),
                Boolean.TRUE.equals(saved.getEnabled()),
                saved.getRequestData());
    }

    @Operation(summary = "Сохранить шаблон request_data для метрики PEC")
    @OpenApiDoc.Mutate200
    @PostMapping("/product-env-config/{cid}/metrics/{mid}/template")
    public PecMetricConfigRow pecTemplate(
            @PathVariable int cid, @PathVariable int mid, @RequestBody PecMetricTemplateBody body) {
        boolean en = Boolean.TRUE.equals(body.enabled());
        JsonNode rd = body.requestData();
        var saved = productEnvMetricService.saveTemplate(cid, mid, en, rd);
        return new PecMetricConfigRow(
                saved.getId(),
                saved.getProductEnvironmentId(),
                saved.getMetricId(),
                Boolean.TRUE.equals(saved.getEnabled()),
                saved.getRequestData());
    }

    @Operation(summary = "Сбросить шаблон метрики PEC к значению по умолчанию")
    @OpenApiDoc.Mutate200
    @PatchMapping("/product-env-config/{cid}/metrics/{mid}/reset-template")
    public PecMetricConfigRow pecReset(@PathVariable int cid, @PathVariable int mid) {
        var saved = productEnvMetricService.resetTemplate(cid, mid);
        return new PecMetricConfigRow(
                saved.getId(),
                saved.getProductEnvironmentId(),
                saved.getMetricId(),
                Boolean.TRUE.equals(saved.getEnabled()),
                saved.getRequestData());
    }
}

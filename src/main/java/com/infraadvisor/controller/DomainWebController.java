package com.infraadvisor.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.dto.ApiDtos.AggregationPolicyRow;
import com.infraadvisor.dto.ApiDtos.HandlerTypeRow;
import com.infraadvisor.dto.ApiDtos.InfraTypeRow;
import com.infraadvisor.dto.ApiDtos.VersionResponse;
import com.infraadvisor.dto.DomainDtos;
import com.infraadvisor.dto.DomainDtos.*;
import com.infraadvisor.dto.InfraDtos.PecMetricConfigRow;
import com.infraadvisor.dto.InfraDtos.PecMetricStatusRow;
import com.infraadvisor.domain.ProductEnvironment;
import com.infraadvisor.domain.Application;
import com.infraadvisor.domain.ContourType;
import com.infraadvisor.domain.Okd;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.repository.EnvironmentRepository;
import com.infraadvisor.repository.ProductEnvironmentRepository;
import com.infraadvisor.repository.ProductRepository;
import com.infraadvisor.service.PecRelationService;
import com.infraadvisor.service.ProductEnvMetricService;
import com.infraadvisor.util.RequestParamInt;
import com.infraadvisor.openapi.OpenApiDoc;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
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

@RestController
@RequiredArgsConstructor
@Tag(
        name = "Домен",
        description =
                "Продукты, контуры (environment), связки продукт–контур (PEC), справочники для UI и версия API.")
public class DomainWebController {

    private final ProductRepository productRepository;
    private final EnvironmentRepository environmentRepository;
    private final ProductEnvironmentRepository productEnvironmentRepository;
    private final ProductEnvMetricService productEnvMetricService;
    private final ObjectMapper objectMapper;
    private final PecRelationService pecRelationService;
    private final JdbcTemplate jdbc;

    @Operation(summary = "Версия REST API (для UI)")
    @OpenApiDoc.Ok200
    @GetMapping("/api/version")
    public VersionResponse version() {
        return new VersionResponse(1);
    }

    @Operation(summary = "Справочник типов обработчиков метрик")
    @OpenApiDoc.Ok200
    @GetMapping("/dict/handler-types")
    public List<HandlerTypeRow> dictHandlerTypes() {
        return jdbc.query(
                "SELECT code, name, description FROM handler_type ORDER BY code",
                (rs, i) -> new HandlerTypeRow(rs.getString("code"), rs.getString("name"), rs.getString("description")));
    }

    @Operation(summary = "Справочник политик агрегации")
    @OpenApiDoc.Ok200
    @GetMapping("/dict/aggregation-policies")
    public List<AggregationPolicyRow> dictAggregationPolicies() {
        return jdbc.query(
                "SELECT code, description FROM aggregation_policy ORDER BY code",
                (rs, i) -> new AggregationPolicyRow(rs.getString("code"), rs.getString("description")));
    }

    @Operation(summary = "Справочник типов инфраструктуры")
    @OpenApiDoc.Ok200
    @GetMapping("/dict/infra-types")
    public List<InfraTypeRow> dictInfraTypes() {
        return jdbc.query(
                "SELECT code, name, description, default_handler_type FROM infra_type ORDER BY code",
                (rs, i) ->
                        new InfraTypeRow(
                                rs.getString("code"),
                                rs.getString("name"),
                                rs.getString("description"),
                                rs.getString("default_handler_type")));
    }

    @Operation(summary = "Список продуктов")
    @OpenApiDoc.ListWithLimit
    @GetMapping({"/product", "/product/"})
    public List<ProductRow> listProducts(@RequestParam(defaultValue = "500") int limit) {
        if (limit < 1 || limit > 5000) {
            throw new IllegalArgumentException("limit должен быть от 1 до 5000");
        }
        return productRepository.findAll(PageRequest.of(0, limit, Sort.by("id"))).getContent().stream()
                .map(DomainDtos::fromApplication)
                .collect(Collectors.toList());
    }

    @Operation(summary = "Продукт по идентификатору")
    @OpenApiDoc.GetById
    @GetMapping("/product/{id}")
    public ProductRow getProduct(@PathVariable int id) {
        return DomainDtos.fromApplication(
                productRepository.findById(id).orElseThrow(() -> new NotFoundException("product")));
    }

    @Operation(summary = "Создать продукт")
    @OpenApiDoc.Mutate200
    @PostMapping("/product")
    public ProductRow createProduct(@RequestBody ProductCreateRequest req) {
        if (req.code() == null || req.code().isBlank()) {
            throw new IllegalArgumentException("Поле code обязательно");
        }
        if (req.name() == null || req.name().isBlank()) {
            throw new IllegalArgumentException("Поле name обязательно");
        }
        Application p = new Application();
        p.setCode(req.code().trim());
        p.setName(req.name().trim());
        p.setDescription(req.description());
        return DomainDtos.fromApplication(productRepository.save(p));
    }

    @Operation(summary = "Обновить продукт (частично)")
    @OpenApiDoc.Mutate200
    @PutMapping("/product/{id}")
    public ProductRow updateProduct(@PathVariable int id, @RequestBody ProductPatchRequest req) {
        Application ex = productRepository.findById(id).orElseThrow(() -> new NotFoundException("product"));
        if (req.code() != null) {
            ex.setCode(req.code());
        }
        if (req.name() != null) {
            ex.setName(req.name());
        }
        ex.setDescription(req.description());
        return DomainDtos.fromApplication(productRepository.save(ex));
    }

    @Operation(summary = "Удалить продукт")
    @OpenApiDoc.Delete204
    @DeleteMapping("/product/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteProduct(@PathVariable int id) {
        productRepository.deleteById(id);
    }

    @Operation(summary = "Список контуров (environment)")
    @OpenApiDoc.ListWithLimit
    @GetMapping({"/environment", "/environment/"})
    public List<EnvironmentRow> listEnv(@RequestParam(defaultValue = "500") int limit) {
        if (limit < 1 || limit > 5000) {
            throw new IllegalArgumentException("limit должен быть от 1 до 5000");
        }
        return environmentRepository.findAll(PageRequest.of(0, limit, Sort.by("id"))).getContent().stream()
                .map(DomainDtos::fromEnvironment)
                .collect(Collectors.toList());
    }

    @Operation(summary = "Контур по идентификатору")
    @OpenApiDoc.GetById
    @GetMapping("/environment/{id}")
    public EnvironmentRow getEnv(@PathVariable int id) {
        return DomainDtos.fromEnvironment(
                environmentRepository.findById(id).orElseThrow(() -> new NotFoundException("environment")));
    }

    @Operation(summary = "Создать контур")
    @OpenApiDoc.Mutate200
    @PostMapping("/environment")
    public EnvironmentRow createEnv(@RequestBody EnvironmentCreateRequest req) {
        if (req.code() == null || req.code().isBlank()) {
            throw new IllegalArgumentException("Поле code обязательно");
        }
        if (req.name() == null || req.name().isBlank()) {
            throw new IllegalArgumentException("Поле name обязательно");
        }
        ContourType e = new ContourType();
        e.setCode(req.code().trim());
        e.setName(req.name().trim());
        return DomainDtos.fromEnvironment(environmentRepository.save(e));
    }

    @Operation(summary = "Обновить контур (код и имя, частично)")
    @OpenApiDoc.Mutate200
    @PutMapping("/environment/{id}")
    public EnvironmentRow updateEnv(@PathVariable int id, @RequestBody EnvironmentUpdateRequest req) {
        ContourType ex = environmentRepository.findById(id).orElseThrow(() -> new NotFoundException("environment"));
        if (req.code() != null) {
            ex.setCode(req.code());
        }
        if (req.name() != null) {
            ex.setName(req.name());
        }
        return DomainDtos.fromEnvironment(environmentRepository.save(ex));
    }

    @Operation(summary = "Удалить контур")
    @OpenApiDoc.Delete204
    @DeleteMapping("/environment/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteEnv(@PathVariable int id) {
        environmentRepository.deleteById(id);
    }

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

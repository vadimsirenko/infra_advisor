package com.infraadvisor.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.infraadvisor.domain.Okd;
import com.infraadvisor.domain.OkdEntity;
import com.infraadvisor.domain.ProductEnvironment;
import com.infraadvisor.dto.InfraDtos;
import com.infraadvisor.dto.InfraDtos.MetricStatusRow;
import com.infraadvisor.dto.InfraDtos.OkResponse;
import com.infraadvisor.dto.InfraDtos.OkdCreateBody;
import com.infraadvisor.dto.InfraDtos.OkdNamespacePatchBody;
import com.infraadvisor.dto.InfraDtos.OkdRow;
import com.infraadvisor.dto.InfraDtos.OkdVmMetricTemplateBody;
import com.infraadvisor.exception.ConflictException;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.repository.EnvironmentRepository;
import com.infraadvisor.repository.MetricCatalogRepository;
import com.infraadvisor.repository.OkdEntityRepository;
import com.infraadvisor.repository.ProductEnvironmentRepository;
import com.infraadvisor.repository.ProductRepository;
import com.infraadvisor.service.InfraMutationService;
import com.infraadvisor.service.OkdVmMetricCollectService;
import com.infraadvisor.service.TagLinkService;
import com.infraadvisor.util.RequestParamInt;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Collections;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * OKD (кластер/namespace) и его метрики.
 *
 * <p>Вынесено из бывшего монолитного {@code InfraWebController}.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "OKD", description = "Кластеры OKD (namespace) и параметры сбора метрик.")
public class OkdWebController {

    private final OkdEntityRepository okdEntityRepository;
    private final ProductEnvironmentRepository productEnvironmentRepository;
    private final ProductRepository productRepository;
    private final EnvironmentRepository environmentRepository;
    private final InfraMutationService infraMutationService;
    private final OkdVmMetricCollectService okdVmMetricCollectService;
    private final MetricCatalogRepository metricCatalogRepository;
    private final JdbcTemplate jdbc;
    private final TagLinkService tagLinkService;

    @Operation(summary = "Список OKD")
    @OpenApiDoc.Ok200
    @GetMapping("/okd")
    public List<OkdRow> listOkd(
            @RequestParam(required = false) String productId,
            @RequestParam(required = false, name = "product_id") String productIdSnake,
            @RequestParam(required = false) String environmentId,
            @RequestParam(required = false, name = "environment_id") String environmentIdSnake) {
        Integer pid = RequestParamInt.optionalInt(productId, productIdSnake);
        Integer eid = RequestParamInt.optionalInt(environmentId, environmentIdSnake);
        return okdEntityRepository.listForFilters(pid, eid).stream()
                .map(this::okdListRowToDto)
                .toList();
    }

    /**
     * Создать OKD для пары продукт+контур: при необходимости создаётся {@code product_environment}
     * без Keycloak-полей; у пары уже может быть PEC только с Keycloak — тогда добавляется namespace.
     */
    @Operation(summary = "Создать OKD в PEC")
    @OpenApiDoc.Created201
    @PostMapping("/okd")
    @ResponseStatus(HttpStatus.CREATED)
    public OkdRow createOkd(@RequestBody OkdCreateBody body) {
        Integer pid = body.productId();
        Integer eid = body.environmentId();
        String ns = body.namespace();
        if (pid == null || eid == null || ns == null || ns.isBlank()) {
            throw new IllegalArgumentException("Укажите product_id, environment_id и непустой namespace");
        }
        ProductEnvironment pec = findOrCreatePec(pid, eid);
        if (pec.getOkdEntity() != null
                && pec.getOkdEntity().getNamespace() != null
                && !pec.getOkdEntity().getNamespace().isBlank()) {
            throw new ConflictException(
                    "Для выбранных продукта и контура OKD уже задан (namespace). Удалите или измените"
                            + " существующую запись через конфигурацию.");
        }
        pec.setOkd(new Okd(ns.trim()));
        ProductEnvironment saved = productEnvironmentRepository.save(pec);
        OkdEntity okd = saved.getOkdEntity();
        if (okd == null) {
            throw new IllegalStateException("OKD не сохранён");
        }
        // По умолчанию у OKD должен быть хотя бы один тэг.
        tagLinkService.setOkdTags(okd.getId(), List.of("okd"));
        return new OkdRow(okd.getId(), okd.getNamespace(), saved.getId(), pid, eid, tagLinkService.okdTags(okd.getId()));
    }

    @Operation(summary = "Сменить namespace OKD")
    @OpenApiDoc.Mutate200
    @PatchMapping("/okd/{id}")
    public OkdRow patchOkd(@PathVariable int id, @RequestBody OkdNamespacePatchBody body) {
        return infraMutationService.patchOkdNamespace(id, body);
    }

    /**
     * Удаляет OKD и связанные записи {@code okd_pod}, {@code okd_collect_config} (каскад / orphanRemoval).
     * Сущности {@code service} не удаляются.
     */
    @Operation(summary = "Удалить OKD и связанные okd_pod / okd_collect_config")
    @OpenApiDoc.Delete204
    @DeleteMapping("/okd/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteOkd(@PathVariable int id) {
        infraMutationService.deleteOkd(id);
    }

    @Operation(summary = "Метрики OKD для UI")
    @OpenApiDoc.GetById
    @GetMapping("/okd/{id}/metrics")
    public List<MetricStatusRow> okdMetrics(@PathVariable int id, @RequestParam(required = false) String catalogInfraType) {
        return okdVmMetricCollectService.metricsForOkd(id, catalogInfraType);
    }

    @Operation(summary = "Инициализировать конфиги метрик для OKD")
    @OpenApiDoc.Mutate200
    @PostMapping("/okd/{id}/metrics/init")
    public List<MetricStatusRow> initOkdMetrics(
            @PathVariable int id, @RequestParam(required = false) String catalogInfraType) {
        okdVmMetricCollectService.initForOkd(id);
        return okdVmMetricCollectService.metricsForOkd(id, catalogInfraType);
    }

    @Operation(summary = "Включить или выключить метрику на OKD")
    @OpenApiDoc.Mutate200
    @PatchMapping("/okd/{oid}/metrics/{mid}/toggle")
    public OkResponse toggleOkdMetric(@PathVariable int oid, @PathVariable int mid, @RequestParam boolean enabled) {
        okdVmMetricCollectService.toggleOkdMetric(oid, mid, enabled);
        return new OkResponse(true);
    }

    @Operation(summary = "Шаблон Prometheus request_data для метрики OKD")
    @OpenApiDoc.Mutate200
    @PostMapping("/okd/{oid}/metrics/{mid}/template")
    public OkResponse saveOkdMetricTemplate(
            @PathVariable int oid, @PathVariable int mid, @RequestBody OkdVmMetricTemplateBody body) {
        boolean enabled = InfraDtos.okdVmTemplateEnabledOrDefault(body.enabled());
        JsonNode rd = body.requestData();
        String rdStr = InfraDtos.jsonNodeToJsonbStringOrNull(rd);

        // Ensure OKD exists
        okdEntityRepository.findById(oid).orElseThrow(() -> new NotFoundException("okd"));
        metricCatalogRepository.findById(mid).orElseThrow(() -> new NotFoundException("metric"));

        jdbc.update(
                """
                INSERT INTO okd_collect_config (okd_id, metric_id, handler_type, request_data, interval_sec, enabled)
                VALUES (?, ?, 'prometheus', ?::jsonb, NULL, ?)
                ON CONFLICT ON CONSTRAINT okd_collect_config_okd_metric_key
                DO UPDATE SET request_data = EXCLUDED.request_data, enabled = EXCLUDED.enabled
                """,
                oid,
                mid,
                rdStr,
                enabled);
        return new OkResponse(true);
    }

    @Operation(summary = "Сбросить шаблон request_data метрики OKD")
    @OpenApiDoc.Mutate200
    @PatchMapping("/okd/{oid}/metrics/{mid}/reset-template")
    public OkResponse resetOkdMetricTemplate(@PathVariable int oid, @PathVariable int mid) {
        okdEntityRepository.findById(oid).orElseThrow(() -> new NotFoundException("okd"));
        metricCatalogRepository.findById(mid).orElseThrow(() -> new NotFoundException("metric"));
        jdbc.update("UPDATE okd_collect_config SET request_data = NULL WHERE okd_id = ? AND metric_id = ?", oid, mid);
        return new OkResponse(true);
    }

    private ProductEnvironment findOrCreatePec(int productId, int environmentId) {
        productRepository.findById(productId).orElseThrow(() -> new NotFoundException("product"));
        environmentRepository.findById(environmentId).orElseThrow(() -> new NotFoundException("environment"));
        return productEnvironmentRepository
                .findFirstByApplicationIdAndContourTypeId(productId, environmentId)
                .orElseGet(
                        () -> {
                            ProductEnvironment c = new ProductEnvironment();
                            c.setApplicationId(productId);
                            c.setContourTypeId(environmentId);
                            return productEnvironmentRepository.save(c);
                        });
    }

    private OkdRow okdListRowToDto(OkdEntityRepository.OkdListRow r) {
        List<String> tags =
                r.getId() != null ? tagLinkService.okdTags(r.getId()) : Collections.emptyList();
        return new OkdRow(
                r.getId(),
                r.getNamespace(),
                r.getProductEnvironmentId(),
                r.getProductId(),
                r.getEnvironmentId(),
                tags);
    }
}


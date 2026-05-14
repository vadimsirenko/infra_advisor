package com.infraadvisor.controller;

import com.infraadvisor.domain.MetricCatalog;
import com.infraadvisor.dto.InfraDtos;
import com.infraadvisor.dto.InfraDtos.MetricCatalogBody;
import com.infraadvisor.dto.InfraDtos.MetricCatalogRow;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.service.TagLinkService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Каталог метрик.
 *
 * <p>Вынесено из бывшего монолитного {@code InfraWebController}.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Каталог метрик", description = "CRUD и список каталога метрик.")
public class MetricCatalogWebController {

    private final com.infraadvisor.repository.MetricCatalogRepository metricCatalogRepository;
    private final TagLinkService tagLinkService;

    @Operation(summary = "Список метрик каталога")
    @OpenApiDoc.ListWithLimit
    @GetMapping({"/metric-catalog", "/metric-catalog/"})
    public List<MetricCatalogRow> listCatalog(@RequestParam(defaultValue = "500") int limit) {
        if (limit < 1 || limit > 5000) {
            throw new IllegalArgumentException("limit должен быть от 1 до 5000");
        }
        return metricCatalogRepository
                .findAll(PageRequest.of(0, limit, Sort.by(Sort.Direction.ASC, "id")))
                .getContent()
                .stream()
                .map(m -> InfraDtos.fromCatalog(m, tagLinkService.metricTags(m.getId())))
                .collect(Collectors.toList());
    }

    @Operation(summary = "Метрика каталога по id")
    @OpenApiDoc.GetById
    @GetMapping("/metric-catalog/{id}")
    public MetricCatalogRow getCatalog(@PathVariable int id) {
        MetricCatalog m = metricCatalogRepository.findById(id).orElseThrow(() -> new NotFoundException("metric"));
        return InfraDtos.fromCatalog(m, tagLinkService.metricTags(m.getId()));
    }

    @Operation(summary = "Создать запись в каталоге метрик")
    @OpenApiDoc.Mutate200
    @PostMapping("/metric-catalog")
    public MetricCatalogRow createCatalog(@RequestBody MetricCatalogBody body) {
        MetricCatalog m = newCatalogFromCatalogBody(body);
        MetricCatalog saved = metricCatalogRepository.save(m);
        return InfraDtos.fromCatalog(saved, tagLinkService.metricTags(saved.getId()));
    }

    @Operation(summary = "Обновить метрику каталога")
    @OpenApiDoc.Mutate200
    @PutMapping("/metric-catalog/{id}")
    public MetricCatalogRow updateCatalog(@PathVariable int id, @RequestBody MetricCatalogBody patch) {
        MetricCatalog ex = metricCatalogRepository.findById(id).orElseThrow(() -> new NotFoundException("metric"));
        mergeCatalogPut(ex, patch);
        MetricCatalog saved = metricCatalogRepository.save(ex);
        return InfraDtos.fromCatalog(saved, tagLinkService.metricTags(saved.getId()));
    }

    @Operation(summary = "Удалить метрику из каталога")
    @OpenApiDoc.Delete204
    @DeleteMapping("/metric-catalog/{id}")
    public void deleteCatalog(@PathVariable int id) {
        metricCatalogRepository.deleteById(id);
    }

    private static MetricCatalog newCatalogFromCatalogBody(MetricCatalogBody b) {
        if (b.code() == null || b.code().isBlank()) {
            throw new IllegalArgumentException("Поле code обязательно");
        }
        if (b.name() == null || b.name().isBlank()) {
            throw new IllegalArgumentException("Поле name обязательно");
        }
        if (b.infraType() == null || b.infraType().isBlank()) {
            throw new IllegalArgumentException("Поле infra_type обязательно");
        }
        if (b.handlerType() == null || b.handlerType().isBlank()) {
            throw new IllegalArgumentException("Поле handler_type обязателен");
        }
        MetricCatalog m = new MetricCatalog();
        m.setCode(b.code().trim());
        m.setName(b.name().trim());
        m.setDescription(b.description());
        m.setUnit(b.unit());
        m.setInfraType(b.infraType().trim());
        m.setAggregation(b.aggregation() != null && !b.aggregation().isBlank() ? b.aggregation() : "max");
        m.setHandlerType(b.handlerType().trim());
        m.setDefaultRequestTemplate(b.defaultRequestTemplate());
        m.setMetricCoeff(InfraDtos.metricCoeffForCreate(b.metricCoeff()));
        m.setChartLabel(normalizeChartLabelNullable(b.chartLabel()));
        return m;
    }

    private static void mergeCatalogPut(MetricCatalog ex, MetricCatalogBody b) {
        if (b.code() != null) {
            ex.setCode(b.code());
        }
        if (b.name() != null) {
            ex.setName(b.name());
        }
        ex.setDescription(b.description());
        ex.setUnit(b.unit());
        ex.setInfraType(b.infraType());
        ex.setAggregation(b.aggregation());
        ex.setHandlerType(b.handlerType());
        ex.setDefaultRequestTemplate(b.defaultRequestTemplate());
        if (b.metricCoeff() != null) {
            ex.setMetricCoeff(InfraDtos.requireMetricCoeffAtLeastOne(b.metricCoeff()));
        }
        ex.setChartLabel(normalizeChartLabelNullable(b.chartLabel()));
    }

    private static String normalizeChartLabelNullable(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}


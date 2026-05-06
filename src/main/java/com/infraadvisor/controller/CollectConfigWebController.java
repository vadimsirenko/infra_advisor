package com.infraadvisor.controller;

import com.infraadvisor.domain.MetricCollectConfig;
import com.infraadvisor.dto.InfraDtos;
import com.infraadvisor.dto.InfraDtos.ApplyPrometheusRequestDataBody;
import com.infraadvisor.dto.InfraDtos.ApplyPrometheusRequestDataResponse;
import com.infraadvisor.dto.InfraDtos.BatchCreateCollectConfigBody;
import com.infraadvisor.dto.InfraDtos.BatchCreateCollectConfigResponse;
import com.infraadvisor.dto.InfraDtos.MetricCollectConfigBody;
import com.infraadvisor.dto.InfraDtos.MetricCollectConfigPartialBody;
import com.infraadvisor.dto.InfraDtos.MetricCollectConfigRow;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.repository.MetricCollectConfigRepository;
import com.infraadvisor.service.CollectConfigOpsService;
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
 * Конфиги сбора метрик по контейнерам ({@code container_collect_config}).
 *
 * <p>Вынесено из бывшего {@code InfraWebController}.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Collect config", description = "Конфиги сбора метрик по сервисам (контейнерам).")
public class CollectConfigWebController {

    private final MetricCollectConfigRepository metricCollectConfigRepository;
    private final CollectConfigOpsService collectConfigOpsService;

    @Operation(summary = "Список конфигов сбора метрик по контейнерам")
    @OpenApiDoc.ListWithLimit
    @GetMapping("/collect-config")
    public List<MetricCollectConfigRow> listCollect(
            @RequestParam(required = false) Integer serviceId,
            @RequestParam(required = false, name = "service_id") Integer serviceIdSnake,
            @RequestParam(defaultValue = "500") int limit) {
        if (limit < 1 || limit > 5000) {
            throw new IllegalArgumentException("limit должен быть от 1 до 5000");
        }
        Integer sid = serviceId != null ? serviceId : serviceIdSnake;
        List<MetricCollectConfig> rows =
                sid != null
                        ? metricCollectConfigRepository.findByContainerIdOrderByMetricId(sid)
                        : metricCollectConfigRepository
                                .findAll(PageRequest.of(0, limit, Sort.by(Sort.Direction.DESC, "id")))
                                .getContent();
        return rows.stream().map(InfraDtos::fromCollectConfig).collect(Collectors.toList());
    }

    @Operation(summary = "Конфиг сбора по id")
    @OpenApiDoc.GetById
    @GetMapping("/collect-config/{id}")
    public MetricCollectConfigRow getCollect(@PathVariable int id) {
        return InfraDtos.fromCollectConfig(
                metricCollectConfigRepository.findById(id).orElseThrow(() -> new NotFoundException("collect-config")));
    }

    @Operation(summary = "Создать конфиг сбора")
    @OpenApiDoc.Mutate200
    @PostMapping("/collect-config")
    public MetricCollectConfigRow createCollect(@RequestBody MetricCollectConfigBody body) {
        MetricCollectConfig c = newCollectFromBody(body);
        return InfraDtos.fromCollectConfig(metricCollectConfigRepository.save(c));
    }

    @Operation(summary = "Upsert конфига сбора по паре контейнер+метрика")
    @OpenApiDoc.Mutate200
    @PostMapping("/collect-config/upsert")
    public MetricCollectConfigRow upsertCollect(@RequestBody MetricCollectConfigBody body) {
        MetricCollectConfig incoming = newCollectFromBody(body);
        return InfraDtos.fromCollectConfig(
                metricCollectConfigRepository
                        .findByContainerIdAndMetricId(incoming.getContainerId(), incoming.getMetricId())
                        .map(
                                ex -> {
                                    ex.setHandlerType(incoming.getHandlerType());
                                    ex.setRequestData(incoming.getRequestData());
                                    ex.setIntervalSec(incoming.getIntervalSec());
                                    ex.setEnabled(incoming.getEnabled());
                                    return metricCollectConfigRepository.save(ex);
                                })
                        .orElseGet(() -> metricCollectConfigRepository.save(incoming)));
    }

    @Operation(summary = "Сбросить request_data конфига сбора")
    @OpenApiDoc.Mutate200
    @PatchMapping("/collect-config/{id}/reset-template")
    public MetricCollectConfigRow resetTpl(@PathVariable int id) {
        MetricCollectConfig ex =
                metricCollectConfigRepository.findById(id).orElseThrow(() -> new NotFoundException("collect-config"));
        ex.setRequestData(null);
        return InfraDtos.fromCollectConfig(metricCollectConfigRepository.save(ex));
    }

    @Operation(summary = "Частично обновить конфиг сбора")
    @OpenApiDoc.Mutate200
    @PutMapping("/collect-config/{id}")
    public MetricCollectConfigRow updateCollect(
            @PathVariable int id, @RequestBody MetricCollectConfigPartialBody body) {
        MetricCollectConfig ex =
                metricCollectConfigRepository.findById(id).orElseThrow(() -> new NotFoundException("collect-config"));
        InfraDtos.applyMetricCollectPartial(ex, body);
        return InfraDtos.fromCollectConfig(metricCollectConfigRepository.save(ex));
    }

    @Operation(summary = "Удалить конфиг сбора")
    @OpenApiDoc.Delete204
    @DeleteMapping("/collect-config/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteCollect(@PathVariable int id) {
        metricCollectConfigRepository.deleteById(id);
    }

    @Operation(summary = "Массово подставить request_data Prometheus по метрике")
    @OpenApiDoc.Mutate200
    @PostMapping("/collect-config/update_request_data_prometheus")
    public ApplyPrometheusRequestDataResponse promTpl(@RequestBody ApplyPrometheusRequestDataBody body) {
        return collectConfigOpsService.applyPrometheusRequestData(body.metricId(), body.requestData());
    }

    @Operation(summary = "Создать конфиги сбора для всех сервисов (батч)")
    @OpenApiDoc.Mutate200
    @PostMapping("/collect-config/batch_create_collect_config_for_all_services")
    public BatchCreateCollectConfigResponse batchCreate(@RequestBody BatchCreateCollectConfigBody body) {
        String handlerType =
                body.handlerType() == null || body.handlerType().isBlank()
                        ? "prometheus"
                        : body.handlerType().trim();
        return collectConfigOpsService.batchCreateForAllServices(
                body.metricId(),
                handlerType,
                body.requestData(),
                body.intervalSec(),
                InfraDtos.batchCreateEnabledOrDefault(body.enabled()));
    }

    private static MetricCollectConfig newCollectFromBody(MetricCollectConfigBody b) {
        MetricCollectConfig c = new MetricCollectConfig();
        c.setMetricId(b.metricId());
        c.setContainerId(b.containerId());
        c.setHandlerType(b.handlerType() != null && !b.handlerType().isBlank() ? b.handlerType() : "prometheus");
        c.setRequestData(b.requestData());
        c.setIntervalSec(b.intervalSec());
        c.setEnabled(b.enabled() != null ? b.enabled() : true);
        return c;
    }
}

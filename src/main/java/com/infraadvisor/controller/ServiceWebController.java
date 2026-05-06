package com.infraadvisor.controller;

import com.infraadvisor.domain.MonitoredService;
import com.infraadvisor.domain.MetricCatalog;
import com.infraadvisor.domain.MetricCollectConfig;
import com.infraadvisor.domain.OkdEntity;
import com.infraadvisor.domain.OkdPodEntity;
import com.infraadvisor.dto.InfraDtos;
import com.infraadvisor.dto.InfraDtos.MetricStatusRow;
import com.infraadvisor.dto.InfraDtos.MetricCollectConfigRow;
import com.infraadvisor.dto.InfraDtos.MonitoredServiceCreateBody;
import com.infraadvisor.dto.InfraDtos.MonitoredServicePatchBody;
import com.infraadvisor.dto.InfraDtos.MonitoredServiceRow;
import com.infraadvisor.dto.InfraDtos.MonitoredServiceViewRow;
import com.infraadvisor.dto.InfraDtos.OkResponse;
import com.infraadvisor.dto.InfraDtos.OkdPodCreateBody;
import com.infraadvisor.dto.InfraDtos.OkdPodPatchBody;
import com.infraadvisor.dto.InfraDtos.OkdPodRow;
import com.infraadvisor.exception.ConflictException;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.repository.MetricCatalogRepository;
import com.infraadvisor.repository.MetricCollectConfigRepository;
import com.infraadvisor.repository.MonitoredServiceRepository;
import com.infraadvisor.repository.OkdEntityRepository;
import com.infraadvisor.repository.OkdPodRepository;
import com.infraadvisor.service.InfraMapping;
import com.infraadvisor.service.ServiceCollectInitService;
import com.infraadvisor.util.RequestParamInt;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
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
 * Контейнеры (сервисы) и их конфиги метрик.
 *
 * <p>Вынесено из бывшего монолитного {@code InfraWebController}, чтобы уменьшить размер контроллера.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Сервисы", description = "Контейнеры (сервисы) и их параметры сбора метрик.")
public class ServiceWebController {

    private final MonitoredServiceRepository monitoredServiceRepository;
    private final ServiceCollectInitService serviceCollectInitService;
    private final MetricCatalogRepository metricCatalogRepository;
    private final MetricCollectConfigRepository metricCollectConfigRepository;
    private final OkdPodRepository okdPodRepository;
    private final OkdEntityRepository okdEntityRepository;
    private final JdbcTemplate jdbc;

    private static MonitoredServiceViewRow mapServiceView(MonitoredServiceRepository.ServiceViewRow r) {
        return new MonitoredServiceViewRow(
                r.getId(),
                r.getCode(),
                r.getName(),
                r.getProductId(),
                r.getEnvironmentId(),
                r.getInfraType(),
                r.getOkdPodId(),
                r.getReplicCount(),
                r.getOkdId(),
                r.getNamespace());
    }

    @Operation(summary = "Список контейнеров (сервисов)")
    @OpenApiDoc.Ok200
    @GetMapping("/service")
    public List<MonitoredServiceViewRow> listServices(
            // Строка: пустой query (environment_id=) не даёт 400 при привязке к Integer
            @RequestParam(required = false) String productId,
            @RequestParam(required = false, name = "product_id") String productIdSnake,
            @RequestParam(required = false) String environmentId,
            @RequestParam(required = false, name = "environment_id") String environmentIdSnake,
            @RequestParam(required = false) String infraType,
            @RequestParam(required = false, name = "infra_type") String infraTypeSnake) {
        Integer pid = RequestParamInt.optionalInt(productId, productIdSnake);
        Integer eid = RequestParamInt.optionalInt(environmentId, environmentIdSnake);
        String it = RequestParamInt.firstNonBlank(infraType, infraTypeSnake);

        if ("keycloak".equals(it)) {
            return monitoredServiceRepository.findServiceViewsKeycloak().stream()
                    .map(ServiceWebController::mapServiceView)
                    .toList();
        }
        return monitoredServiceRepository.findServiceViewsViaOkdPec(pid, eid).stream()
                .map(ServiceWebController::mapServiceView)
                .toList();
    }

    @Operation(summary = "Контейнер по идентификатору")
    @OpenApiDoc.GetById
    @GetMapping("/service/{id}")
    public MonitoredServiceViewRow getService(@PathVariable int id) {
        MonitoredServiceRepository.ServiceViewRow row = monitoredServiceRepository.findServiceViewById(id);
        if (row == null) {
            throw new NotFoundException("service");
        }
        return mapServiceView(row);
    }

    @Operation(summary = "Создать контейнер (сервис)")
    @OpenApiDoc.Mutate200
    @PostMapping("/service")
    public MonitoredServiceRow createService(@RequestBody MonitoredServiceCreateBody body) {
        if (body.productId() == null) {
            throw new IllegalArgumentException("Укажите product_id для container");
        }
        String code = body.code() != null ? body.code().trim() : "";
        if (code.isBlank()) {
            throw new IllegalArgumentException("Поле code обязательно");
        }
        String name = body.name() != null && !body.name().isBlank() ? body.name().trim() : code;
        MonitoredService s = new MonitoredService();
        s.setId(null);
        s.setProductId(body.productId());
        s.setCode(code);
        s.setName(name);
        MonitoredService saved = monitoredServiceRepository.save(s);
        serviceCollectInitService.initForService(saved.getId());
        return InfraDtos.fromMonitoredService(saved);
    }

    @Operation(summary = "Обновить контейнер (код и имя)")
    @OpenApiDoc.Mutate200
    @PutMapping("/service/{id}")
    public MonitoredServiceRow updateService(@PathVariable int id, @RequestBody MonitoredServicePatchBody patch) {
        MonitoredService ex =
                monitoredServiceRepository.findById(id).orElseThrow(() -> new NotFoundException("service"));
        if (patch.code() != null) {
            ex.setCode(patch.code());
        }
        if (patch.name() != null) {
            ex.setName(patch.name());
        }
        return InfraDtos.fromMonitoredService(monitoredServiceRepository.save(ex));
    }

    @Operation(summary = "Удалить контейнер и связанные collect_target")
    @OpenApiDoc.Delete204
    @DeleteMapping("/service/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteService(@PathVariable int id) {
        // DB schema has ON DELETE CASCADE for:
        // - okd_pod.container_id → container.id
        // - container_collect_config.container_id → container.id
        // - collect_target.container_id → container.id → metrics.collect_target_id
        // Still, delete collect_target explicitly to ensure metrics are removed even in legacy DBs.
        jdbc.update("DELETE FROM collect_target WHERE container_id = ?", id);
        monitoredServiceRepository.deleteById(id);
    }

    @Operation(summary = "Метрики сервиса для UI")
    @OpenApiDoc.GetById
    @GetMapping("/service/{id}/metrics")
    public List<MetricStatusRow> serviceMetrics(
            @PathVariable int id, @RequestParam(required = false) String catalogInfraType) {
        monitoredServiceRepository.findById(id).orElseThrow(() -> new NotFoundException("service"));
        return serviceCollectInitService.metricsWithStatus(id, catalogInfraType);
    }

    @Operation(summary = "Инициализировать конфиги метрик для сервиса")
    @OpenApiDoc.Mutate200
    @PostMapping("/service/{id}/metrics/init")
    public List<MetricStatusRow> initServiceMetrics(
            @PathVariable int id, @RequestParam(required = false) String catalogInfraType) {
        monitoredServiceRepository.findById(id).orElseThrow(() -> new NotFoundException("service"));
        serviceCollectInitService.initForService(id);
        return serviceCollectInitService.metricsWithStatus(id, catalogInfraType);
    }

    @Operation(summary = "Включить или выключить метрику на контейнере")
    @OpenApiDoc.Mutate200
    @PatchMapping("/service/{sid}/metrics/{mid}/toggle")
    public MetricCollectConfigRow toggleServiceMetric(
            @PathVariable int sid, @PathVariable int mid, @RequestParam boolean enabled) {
        monitoredServiceRepository.findById(sid).orElseThrow(() -> new NotFoundException("service"));
        MetricCatalog mc =
                metricCatalogRepository.findById(mid).orElseThrow(() -> new NotFoundException("metric"));
        String handler =
                mc.getHandlerType() != null && !mc.getHandlerType().isBlank()
                        ? mc.getHandlerType()
                        : InfraMapping.handlerForInfra(mc.getInfraType());
        MetricCollectConfig c =
                metricCollectConfigRepository
                        .findByContainerIdAndMetricId(sid, mid)
                        .orElseGet(
                                () -> {
                                    MetricCollectConfig n = new MetricCollectConfig();
                                    n.setContainerId(sid);
                                    n.setMetricId(mid);
                                    n.setHandlerType(handler);
                                    n.setRequestData(null);
                                    n.setIntervalSec(null);
                                    n.setEnabled(true);
                                    return n;
                                });
        c.setEnabled(enabled);
        return InfraDtos.fromCollectConfig(metricCollectConfigRepository.save(c));
    }

    @Operation(summary = "Привязать сервис к OKD (okd_pod)")
    @OpenApiDoc.Created201
    @PostMapping("/okd-pod")
    @ResponseStatus(HttpStatus.CREATED)
    public OkdPodRow createOkdPod(@RequestBody OkdPodCreateBody body) {
        if (okdPodRepository.existsByOkd_IdAndService_Id(body.okdId(), body.serviceId())) {
            throw new ConflictException(
                    "Этот сервис уже привязан к выбранному OKD (одна запись okd_pod на пару «кластер OKD + сервис»).");
        }
        OkdEntity okd = okdEntityRepository.findById(body.okdId()).orElseThrow(() -> new NotFoundException("okd"));
        MonitoredService svc =
                monitoredServiceRepository
                        .findById(body.serviceId())
                        .orElseThrow(() -> new NotFoundException("service"));
        OkdPodEntity pod = new OkdPodEntity();
        pod.setOkd(okd);
        pod.setService(svc);
        OkdPodEntity saved = okdPodRepository.save(pod);
        return new OkdPodRow(saved.getId(), body.okdId(), body.serviceId());
    }

    @Operation(summary = "Сменить OKD у записи okd_pod")
    @OpenApiDoc.Mutate200
    @PatchMapping("/okd-pod/{id}")
    public OkdPodRow patchOkdPod(@PathVariable int id, @RequestBody OkdPodPatchBody body) {
        OkdPodEntity pod = okdPodRepository.findById(id).orElseThrow(() -> new NotFoundException("okd-pod"));
        if (body.okdId() == null) {
            return new OkdPodRow(pod.getId(), pod.getOkd().getId(), pod.getService().getId());
        }
        int newOkd = body.okdId();
        Integer serviceId = pod.getService().getId();
        if (okdPodRepository.existsByOkd_IdAndService_IdAndIdNot(newOkd, serviceId, id)) {
            throw new ConflictException(
                    "Этот сервис уже привязан к выбранному OKD (одна запись okd_pod на пару «кластер OKD + сервис»).");
        }
        OkdEntity okd = okdEntityRepository.findById(newOkd).orElseThrow(() -> new NotFoundException("okd"));
        pod.setOkd(okd);
        OkdPodEntity saved = okdPodRepository.save(pod);
        return new OkdPodRow(saved.getId(), saved.getOkd().getId(), saved.getService().getId());
    }

    @Operation(summary = "Удалить okd_pod и связанный collect_target для контейнера")
    @OpenApiDoc.Delete204
    @DeleteMapping("/okd-pod/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public OkResponse deleteOkdPod(@PathVariable int id) {
        // Requirement: when okd_pod is removed, also remove collect_target+metrics for this container.
        // collect_target has FK to container and metrics has FK to collect_target, so deleting collect_target
        // is sufficient (DB cascades metrics).
        Integer containerId =
                jdbc.query(
                                "SELECT container_id FROM okd_pod WHERE id = ?",
                                (rs, i) -> rs.getInt(1),
                                id)
                        .stream()
                        .findFirst()
                        .orElse(null);
        if (containerId != null) {
            jdbc.update(
                    "DELETE FROM collect_target WHERE infra_type = 'okd_container' AND container_id = ?", containerId);
        }
        okdPodRepository.deleteById(id);
        return new OkResponse(true);
    }
}


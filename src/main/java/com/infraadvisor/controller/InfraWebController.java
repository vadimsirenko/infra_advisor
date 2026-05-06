package com.infraadvisor.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.infraadvisor.exception.ConflictException;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.domain.MetricCatalog;
import com.infraadvisor.domain.MetricCollectConfig;
import com.infraadvisor.domain.MetricPoint;
import com.infraadvisor.domain.ProductEnvironment;
import com.infraadvisor.domain.MonitoredService;
import com.infraadvisor.domain.Okd;
import com.infraadvisor.domain.OkdEntity;
import com.infraadvisor.domain.OkdPodEntity;
import com.infraadvisor.repository.EnvironmentRepository;
import com.infraadvisor.repository.MetricCatalogRepository;
import com.infraadvisor.repository.MetricCollectConfigRepository;
import com.infraadvisor.repository.MonitoredServiceRepository;
import com.infraadvisor.repository.OkdEntityRepository;
import com.infraadvisor.repository.OkdPodRepository;
import com.infraadvisor.repository.ProductEnvironmentRepository;
import com.infraadvisor.repository.ProductRepository;
import com.infraadvisor.repository.VirtualMachineEntityRepository;
import com.infraadvisor.service.CollectConfigOpsService;
import com.infraadvisor.service.CollectTemplateCsvService;
import com.infraadvisor.service.InfraCsvExportService;
import com.infraadvisor.service.InfraMapping;
import com.infraadvisor.service.InfraMutationService;
import com.infraadvisor.service.MetricSeriesService;
import com.infraadvisor.service.OkdVmMetricCollectService;
import com.infraadvisor.service.ServiceCollectInitService;
import com.infraadvisor.dto.InfraCsvImportDtos;
import com.infraadvisor.dto.InfraDtos;
import com.infraadvisor.dto.InfraDtos.*;
import com.infraadvisor.service.infracsv.InfraCsvImportService;
import com.infraadvisor.util.RequestParamInt;
import com.infraadvisor.openapi.OpenApiDoc;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequiredArgsConstructor
@Tag(
        name = "Инфраструктура",
        description =
                "Контейнеры (сервисы), OKD и VM, okd_pod, каталог метрик, collect_config, точки metrics и служебные операции сбора.")
public class InfraWebController {

    private final MonitoredServiceRepository monitoredServiceRepository;
    private final MetricCatalogRepository metricCatalogRepository;
    private final MetricCollectConfigRepository metricCollectConfigRepository;
    private final ServiceCollectInitService serviceCollectInitService;
    private final OkdVmMetricCollectService okdVmMetricCollectService;
    private final OkdPodRepository okdPodRepository;
    private final OkdEntityRepository okdEntityRepository;
    private final VirtualMachineEntityRepository virtualMachineEntityRepository;
    private final ProductEnvironmentRepository productEnvironmentRepository;
    private final ProductRepository productRepository;
    private final EnvironmentRepository environmentRepository;
    private final MetricSeriesService metricSeriesService;
    private final CollectConfigOpsService collectConfigOpsService;
    private final CollectTemplateCsvService collectTemplateCsvService;
    private final InfraCsvExportService infraCsvExportService;
    private final InfraMutationService infraMutationService;
    private final InfraCsvImportService infraCsvImportService;
    private final JdbcTemplate jdbc;

    @Operation(summary = "Экспорт кастомных шаблонов сбора (request_data) в CSV для переноса")
    @GetMapping(value = "/collect-config/templates/export", produces = "text/csv; charset=utf-8")
    public String exportCollectTemplatesCsv() {
        return collectTemplateCsvService.exportCsv();
    }

    @Operation(summary = "Импорт кастомных шаблонов сбора (request_data) из CSV (upsert)")
    @PostMapping("/collect-config/templates/import")
    public CollectTemplateCsvImportResult importCollectTemplatesCsv(@RequestBody CollectTemplateCsvImportBody body) {
        String csv = body != null ? body.csv() : null;
        return collectTemplateCsvService.importCsv(csv);
    }

    @Operation(summary = "Экспорт инфраструктуры (OKD и VM) в CSV для переноса/импорта")
    @GetMapping(value = "/infra/export", produces = "text/csv; charset=utf-8")
    public String exportInfraCsv() {
        return infraCsvExportService.exportCsv();
    }

    @Operation(summary = "Импорт OKD и VM из CSV (разделитель «;», пять колонок до Name)")
    @OpenApiDoc.Ok200
    @PostMapping(value = "/infra/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public InfraCsvImportDtos.InfraCsvImportResponse importInfraCsv(@RequestParam("file") MultipartFile file)
            throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Загрузите непустой CSV-файл в поле file");
        }
        String raw = new String(file.getBytes(), StandardCharsets.UTF_8);
        return infraCsvImportService.importUtf8(raw);
    }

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
                    .map(InfraWebController::mapServiceView)
                    .toList();
        }
        return monitoredServiceRepository.findServiceViewsViaOkdPec(pid, eid).stream()
                .map(InfraWebController::mapServiceView)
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
        MonitoredService ex = monitoredServiceRepository.findById(id).orElseThrow(() -> new NotFoundException("service"));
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
                .map(InfraWebController::okdListRowToDto)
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
        return new OkdRow(okd.getId(), okd.getNamespace(), saved.getId(), pid, eid);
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

    private static OkdRow okdListRowToDto(OkdEntityRepository.OkdListRow r) {
        return new OkdRow(
                r.getId(),
                r.getNamespace(),
                r.getProductEnvironmentId(),
                r.getProductId(),
                r.getEnvironmentId());
    }

    @Operation(summary = "Метрики OKD для UI")
    @OpenApiDoc.GetById
    @GetMapping("/okd/{id}/metrics")
    public List<MetricStatusRow> okdMetrics(
            @PathVariable int id, @RequestParam(required = false) String catalogInfraType) {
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
    public OkResponse toggleOkdMetric(
            @PathVariable int oid, @PathVariable int mid, @RequestParam boolean enabled) {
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
        jdbc.update(
                "UPDATE okd_collect_config SET request_data = NULL WHERE okd_id = ? AND metric_id = ?",
                oid,
                mid);
        return new OkResponse(true);
    }

    @Operation(summary = "Список виртуальных машин")
    @OpenApiDoc.Ok200
    @GetMapping("/virtual-machine")
    public List<VmRow> listVirtualMachines(
            @RequestParam(required = false) String productId,
            @RequestParam(required = false, name = "product_id") String productIdSnake,
            @RequestParam(required = false) String environmentId,
            @RequestParam(required = false, name = "environment_id") String environmentIdSnake) {
        Integer pid = RequestParamInt.optionalInt(productId, productIdSnake);
        Integer eid = RequestParamInt.optionalInt(environmentId, environmentIdSnake);
        return virtualMachineEntityRepository.listForFilters(pid, eid).stream()
                .map(InfraWebController::vmListRowToDto)
                .toList();
    }

    private static VmRow vmListRowToDto(VirtualMachineEntityRepository.VmListRow r) {
        return new VmRow(
                r.getId(),
                r.getHostName(),
                r.getIp(),
                r.getProductEnvironmentId(),
                r.getProductId(),
                r.getEnvironmentId());
    }

    @Operation(summary = "Создать виртуальную машину в PEC")
    @OpenApiDoc.Created201
    @PostMapping("/virtual-machine")
    @ResponseStatus(HttpStatus.CREATED)
    public VmRow createVirtualMachine(@RequestBody VmCreateBody body) {
        return infraMutationService.createVirtualMachine(body);
    }

    @Operation(summary = "Частично обновить VM (host_name / ip)")
    @OpenApiDoc.Mutate200
    @PatchMapping("/virtual-machine/{id}")
    public VmRow patchVirtualMachine(@PathVariable int id, @RequestBody VmPatchBody body) {
        return infraMutationService.patchVirtualMachine(id, body);
    }

    @Operation(summary = "Удалить виртуальную машину")
    @OpenApiDoc.Delete204
    @DeleteMapping("/virtual-machine/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteVirtualMachine(@PathVariable int id) {
        infraMutationService.deleteVirtualMachine(id);
    }

    @Operation(summary = "Метрики VM для UI")
    @OpenApiDoc.GetById
    @GetMapping("/virtual-machine/{id}/metrics")
    public List<MetricStatusRow> vmMetrics(
            @PathVariable int id, @RequestParam(required = false) String catalogInfraType) {
        return okdVmMetricCollectService.metricsForVirtualMachine(id, catalogInfraType);
    }

    @Operation(summary = "Найти collect_target по OKD или VM")
    @OpenApiDoc.AnalyzeOrReport
    @GetMapping("/collect-target/resolve")
    public CollectTargetResolveResponse resolveCollectTarget(
            @RequestParam(required = false) String infraType,
            @RequestParam(required = false, name = "infra_type") String infraTypeSnake,
            @RequestParam(required = false) Integer okdId,
            @RequestParam(required = false, name = "okd_id") Integer okdIdSnake,
            @RequestParam(required = false) Integer virtualMachineId,
            @RequestParam(required = false, name = "virtual_machine_id") Integer virtualMachineIdSnake) {
        String infra = infraType != null ? infraType : infraTypeSnake;
        Integer okd = okdId != null ? okdId : okdIdSnake;
        Integer vm = virtualMachineId != null ? virtualMachineId : virtualMachineIdSnake;

        String it = infra == null ? "" : infra.trim().toLowerCase();
        return switch (it) {
            case "okd" -> {
                if (okd == null) throw new IllegalArgumentException("okd_id обязателен для infra_type=okd");
                Integer id =
                        jdbc.query(
                                        "SELECT id FROM collect_target WHERE infra_type='okd' AND okd_id = ? LIMIT 1",
                                        (rs, i) -> (Integer) rs.getObject(1),
                                        okd)
                                .stream()
                                .findFirst()
                                .orElse(null);
                yield new CollectTargetResolveResponse(id);
            }
            case "vm" -> {
                if (vm == null) throw new IllegalArgumentException("virtual_machine_id обязателен для infra_type=vm");
                Integer id =
                        jdbc.query(
                                        "SELECT id FROM collect_target WHERE infra_type='vm' AND virtual_machine_id = ? LIMIT 1",
                                        (rs, i) -> (Integer) rs.getObject(1),
                                        vm)
                                .stream()
                                .findFirst()
                                .orElse(null);
                yield new CollectTargetResolveResponse(id);
            }
            default -> throw new IllegalArgumentException("infra_type должен быть okd или vm");
        };
    }

    @Operation(summary = "Инициализировать конфиги метрик для VM")
    @OpenApiDoc.Mutate200
    @PostMapping("/virtual-machine/{id}/metrics/init")
    public List<MetricStatusRow> initVmMetrics(
            @PathVariable int id, @RequestParam(required = false) String catalogInfraType) {
        okdVmMetricCollectService.initForVirtualMachine(id);
        return okdVmMetricCollectService.metricsForVirtualMachine(id, catalogInfraType);
    }

    @Operation(summary = "Включить или выключить метрику на VM")
    @OpenApiDoc.Mutate200
    @PatchMapping("/virtual-machine/{vid}/metrics/{mid}/toggle")
    public OkResponse toggleVmMetric(
            @PathVariable int vid, @PathVariable int mid, @RequestParam boolean enabled) {
        okdVmMetricCollectService.toggleVirtualMachineMetric(vid, mid, enabled);
        return new OkResponse(true);
    }

    @Operation(summary = "Шаблон Prometheus request_data для метрики VM")
    @OpenApiDoc.Mutate200
    @PostMapping("/virtual-machine/{vid}/metrics/{mid}/template")
    public OkResponse saveVmMetricTemplate(
            @PathVariable int vid, @PathVariable int mid, @RequestBody OkdVmMetricTemplateBody body) {
        boolean enabled = InfraDtos.okdVmTemplateEnabledOrDefault(body.enabled());
        JsonNode rd = body.requestData();
        String rdStr = InfraDtos.jsonNodeToJsonbStringOrNull(rd);

        virtualMachineEntityRepository.findById(vid).orElseThrow(() -> new NotFoundException("virtual-machine"));
        metricCatalogRepository.findById(mid).orElseThrow(() -> new NotFoundException("metric"));
        // Иначе воркер коллектора не построит задачи: collect_target нужен для каждой цели сбора.
        okdVmMetricCollectService.resolveOrInsertVmCollectTarget(vid);

        jdbc.update(
                """
                INSERT INTO virtual_machine_collect_config (virtual_machine_id, metric_id, handler_type, request_data, interval_sec, enabled)
                VALUES (?, ?, 'prometheus', ?::jsonb, NULL, ?)
                ON CONFLICT ON CONSTRAINT vm_collect_config_vm_metric_key
                DO UPDATE SET request_data = EXCLUDED.request_data, enabled = EXCLUDED.enabled
                """,
                vid,
                mid,
                rdStr,
                enabled);
        return new OkResponse(true);
    }

    @Operation(summary = "Сбросить шаблон request_data метрики VM")
    @OpenApiDoc.Mutate200
    @PatchMapping("/virtual-machine/{vid}/metrics/{mid}/reset-template")
    public OkResponse resetVmMetricTemplate(@PathVariable int vid, @PathVariable int mid) {
        virtualMachineEntityRepository.findById(vid).orElseThrow(() -> new NotFoundException("virtual-machine"));
        metricCatalogRepository.findById(mid).orElseThrow(() -> new NotFoundException("metric"));
        jdbc.update(
                "UPDATE virtual_machine_collect_config SET request_data = NULL WHERE virtual_machine_id = ? AND metric_id = ?",
                vid,
                mid);
        return new OkResponse(true);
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
                monitoredServiceRepository.findById(body.serviceId()).orElseThrow(() -> new NotFoundException("service"));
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
            jdbc.update("DELETE FROM collect_target WHERE infra_type = 'okd_container' AND container_id = ?", containerId);
        }
        okdPodRepository.deleteById(id);
        return new OkResponse(true);
    }

    @Operation(summary = "Включить или выключить метрику на контейнере")
    @OpenApiDoc.Mutate200
    @PatchMapping("/service/{sid}/metrics/{mid}/toggle")
    public MetricCollectConfigRow toggleServiceMetric(
            @PathVariable int sid, @PathVariable int mid, @RequestParam boolean enabled) {
        monitoredServiceRepository.findById(sid).orElseThrow(() -> new NotFoundException("service"));
        MetricCatalog mc =
                metricCatalogRepository
                        .findById(mid)
                        .orElseThrow(() -> new NotFoundException("metric"));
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
                .map(InfraDtos::fromCatalog)
                .collect(Collectors.toList());
    }

    @Operation(summary = "Метрика каталога по id")
    @OpenApiDoc.GetById
    @GetMapping("/metric-catalog/{id}")
    public MetricCatalogRow getCatalog(@PathVariable int id) {
        return InfraDtos.fromCatalog(
                metricCatalogRepository.findById(id).orElseThrow(() -> new NotFoundException("metric")));
    }

    @Operation(summary = "Создать запись в каталоге метрик")
    @OpenApiDoc.Mutate200
    @PostMapping("/metric-catalog")
    public MetricCatalogRow createCatalog(@RequestBody MetricCatalogBody body) {
        MetricCatalog m = newCatalogFromCatalogBody(body);
        return InfraDtos.fromCatalog(metricCatalogRepository.save(m));
    }

    @Operation(summary = "Обновить метрику каталога")
    @OpenApiDoc.Mutate200
    @PutMapping("/metric-catalog/{id}")
    public MetricCatalogRow updateCatalog(@PathVariable int id, @RequestBody MetricCatalogBody patch) {
        MetricCatalog ex = metricCatalogRepository.findById(id).orElseThrow(() -> new NotFoundException("metric"));
        mergeCatalogPut(ex, patch);
        return InfraDtos.fromCatalog(metricCatalogRepository.save(ex));
    }

    @Operation(summary = "Удалить метрику из каталога")
    @OpenApiDoc.Delete204
    @DeleteMapping("/metric-catalog/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteCatalog(@PathVariable int id) {
        metricCatalogRepository.deleteById(id);
    }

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

    @Operation(summary = "Список точек метрик из таблицы metrics")
    @OpenApiDoc.QueryGet
    @GetMapping({"/metric", "/metric/"})
    public List<MetricPointRow> listMetricPoints(
            @RequestParam(required = false) Integer serviceId,
            @RequestParam(required = false, name = "service_id") Integer serviceIdSnake,
            @RequestParam(required = false) Integer collectTargetId,
            @RequestParam(required = false, name = "collect_target_id") Integer collectTargetIdSnake,
            @RequestParam(required = false) Integer metricId,
            @RequestParam(required = false, name = "metric_id") Integer metricIdSnake,
            @RequestParam(required = false) String fromTs,
            @RequestParam(required = false, name = "from_ts") String fromTsSnake,
            @RequestParam(required = false) String toTs,
            @RequestParam(required = false, name = "to_ts") String toTsSnake,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "5000") int size) {
        Integer sid = serviceId != null ? serviceId : serviceIdSnake;
        Integer ctId = collectTargetId != null ? collectTargetId : collectTargetIdSnake;
        Integer mid = metricId != null ? metricId : metricIdSnake;
        Instant from = parseInstantLenient(fromTs != null ? fromTs : fromTsSnake, "from_ts");
        Instant to = parseInstantLenient(toTs != null ? toTs : toTsSnake, "to_ts");
        if (from == null || to == null) {
            throw new IllegalArgumentException("from_ts и to_ts обязательны");
        }
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("to_ts должен быть >= from_ts");
        }
        long days = ChronoUnit.DAYS.between(from, to);
        if (days > 92) {
            throw new IllegalArgumentException("Диапазон дат слишком большой (макс 92 дня)");
        }
        if (page < 0) {
            throw new IllegalArgumentException("page должен быть >= 0");
        }
        if (size < 1 || size > 20000) {
            throw new IllegalArgumentException("size должен быть от 1 до 20000");
        }
        List<MetricPoint> raw =
                ctId != null
                        ? metricSeriesService.listByCollectTarget(ctId, mid, from, to, page, size)
                        : metricSeriesService.list(sid, mid, from, to, page, size);
        return raw.stream().map(InfraDtos::fromMetricPoint).collect(Collectors.toList());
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

    /**
     * UI присылает {@code YYYY-MM-DDTHH:mm:ss} без timezone — Spring не может привязать к {@link Instant}.
     * Интерпретируем такие значения как UTC (совместимо с /analyze).
     */
    private static Instant parseInstantLenient(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim();
        try {
            return Instant.parse(s);
        } catch (DateTimeParseException ignored) {
            // fall through
        }
        try {
            return OffsetDateTime.parse(s).toInstant();
        } catch (DateTimeParseException ignored) {
            // fall through
        }
        try {
            return LocalDateTime.parse(s, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                    .atOffset(ZoneOffset.UTC)
                    .toInstant();
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException(
                    field
                            + ": ожидается ISO-8601 (например 2026-04-01T00:00:00Z или "
                            + "2026-04-01T00:00:00)");
        }
    }
}

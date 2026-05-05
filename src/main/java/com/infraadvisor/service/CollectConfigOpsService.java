package com.infraadvisor.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infraadvisor.domain.MetricCollectConfig;
import com.infraadvisor.domain.MonitoredService;
import com.infraadvisor.dto.InfraDtos.ApplyPrometheusRequestDataResponse;
import com.infraadvisor.dto.InfraDtos.BatchCreateCollectConfigResponse;
import com.infraadvisor.dto.InfraDtos.BatchCreateErrorRow;
import com.infraadvisor.repository.MetricCollectConfigRepository;
import com.infraadvisor.repository.MonitoredServiceRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CollectConfigOpsService {

    private final MetricCollectConfigRepository collectConfigRepository;
    private final MonitoredServiceRepository monitoredServiceRepository;
    private final ObjectMapper objectMapper;

    public CollectConfigOpsService(
            MetricCollectConfigRepository collectConfigRepository,
            MonitoredServiceRepository monitoredServiceRepository,
            ObjectMapper objectMapper) {
        this.collectConfigRepository = collectConfigRepository;
        this.monitoredServiceRepository = monitoredServiceRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public ApplyPrometheusRequestDataResponse applyPrometheusRequestData(int metricId, JsonNode requestData) {
        if (requestData == null || requestData.isNull() || (requestData.isObject() && requestData.isEmpty())) {
            return new ApplyPrometheusRequestDataResponse("error", "Поле request_data не может быть пустым.", List.of());
        }
        List<Integer> updatedIds = new ArrayList<>();
        List<MetricCollectConfig> configs =
                collectConfigRepository.findByHandlerTypeAndMetricId("prometheus", metricId);
        if (configs.isEmpty()) {
            return new ApplyPrometheusRequestDataResponse("ok", null, updatedIds);
        }
        List<Integer> containerIds =
                configs.stream().map(MetricCollectConfig::getContainerId).distinct().toList();
        Map<Integer, MonitoredService> svcById =
                monitoredServiceRepository.findAllById(containerIds).stream()
                        .collect(Collectors.toMap(MonitoredService::getId, Function.identity()));
        for (MetricCollectConfig cfg : configs) {
            MonitoredService svc = svcById.get(cfg.getContainerId());
            if (svc == null) {
                throw new IllegalStateException("container " + cfg.getContainerId());
            }
            ObjectNode merged =
                    requestData != null && requestData.isObject()
                            ? ((ObjectNode) requestData).deepCopy()
                            : objectMapper.createObjectNode();
            merged.put("container", svc.getCode());
            merged.put("hostname", svc.getName() != null ? svc.getName() : "");
            cfg.setRequestData(merged);
            updatedIds.add(cfg.getId());
        }
        collectConfigRepository.saveAll(configs);
        return new ApplyPrometheusRequestDataResponse("ok", null, updatedIds);
    }

    @Transactional
    public BatchCreateCollectConfigResponse batchCreateForAllServices(
            int metricId, String handlerType, JsonNode requestData, Integer intervalSec, boolean enabled) {
        List<Integer> created = new ArrayList<>();
        List<BatchCreateErrorRow> errors = new ArrayList<>();
        for (MonitoredService svc : monitoredServiceRepository.findAll()) {
            try {
                ObjectNode rd =
                        (requestData != null && requestData.isObject())
                                ? ((ObjectNode) requestData).deepCopy()
                                : objectMapper.createObjectNode();
                rd.put("container", svc.getCode());
                rd.put("hostname", svc.getName() != null ? svc.getName() : "");
                MetricCollectConfig c = new MetricCollectConfig();
                c.setMetricId(metricId);
                c.setContainerId(svc.getId());
                c.setHandlerType(handlerType);
                c.setRequestData(rd);
                c.setIntervalSec(intervalSec);
                c.setEnabled(enabled);
                collectConfigRepository.save(c);
                created.add(c.getId());
            } catch (Exception ex) {
                errors.add(new BatchCreateErrorRow(svc.getId(), String.valueOf(ex.getMessage())));
            }
        }
        return new BatchCreateCollectConfigResponse(created, errors);
    }
}

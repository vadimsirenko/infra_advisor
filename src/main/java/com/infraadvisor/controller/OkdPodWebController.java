package com.infraadvisor.controller;

import com.infraadvisor.domain.MonitoredService;
import com.infraadvisor.domain.OkdEntity;
import com.infraadvisor.domain.OkdPodEntity;
import com.infraadvisor.dto.InfraDtos.OkResponse;
import com.infraadvisor.dto.InfraDtos.OkdPodCreateBody;
import com.infraadvisor.dto.InfraDtos.OkdPodPatchBody;
import com.infraadvisor.dto.InfraDtos.OkdPodRow;
import com.infraadvisor.exception.ConflictException;
import com.infraadvisor.exception.NotFoundException;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.repository.MonitoredServiceRepository;
import com.infraadvisor.repository.OkdEntityRepository;
import com.infraadvisor.repository.OkdPodRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Связь контейнера (сервиса) с кластером OKD — сущность {@code okd_pod}.
 *
 * <p>Вынесено из {@link ServiceWebController}, чтобы разделить CRUD сервисов и привязку к OKD.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "OKD", description = "Привязка контейнеров к кластеру (okd_pod).")
public class OkdPodWebController {

    private final OkdPodRepository okdPodRepository;
    private final OkdEntityRepository okdEntityRepository;
    private final MonitoredServiceRepository monitoredServiceRepository;
    private final JdbcTemplate jdbc;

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

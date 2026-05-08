package com.infraadvisor.controller;

import com.infraadvisor.dto.ResourceDetailSnapshotDtos.SnapshotResponse;
import com.infraadvisor.openapi.OpenApiDoc;
import com.infraadvisor.service.snapshot.AnalysisSnapshotService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Единый API для карточки ресурса: рекомендации + сайзинг из одного снапшота.
 *
 * <p>Если снапшота ещё нет — ставим расчёт в очередь и возвращаем статус {@code QUEUED}.
 */
@RestController
@RequiredArgsConstructor
@Tag(name = "Карточка ресурса", description = "Снапшоты анализа для карточки (единый источник данных).")
public class ResourceDetailSnapshotWebController {

    private final AnalysisSnapshotService snapshotService;

    @Operation(summary = "Снапшот карточки ресурса (VM/OKD)")
    @OpenApiDoc.Ok200
    @GetMapping("/resource-detail/snapshot")
    public SnapshotResponse snapshot(
            @RequestParam(name = "infra_type") String infraType,
            @RequestParam(required = false, name = "virtual_machine_id") Integer virtualMachineId,
            @RequestParam(required = false, name = "okd_id") Integer okdId,
            @RequestParam(required = false, name = "from_ts") String fromTs,
            @RequestParam(required = false, name = "to_ts") String toTs) {
        return snapshotService.getOrEnqueueVmOkdSnapshot(infraType, virtualMachineId, okdId, fromTs, toTs);
    }
}


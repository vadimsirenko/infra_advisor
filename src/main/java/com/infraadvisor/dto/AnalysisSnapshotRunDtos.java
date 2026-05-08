package com.infraadvisor.dto;

/** DTO для ручного запуска пересчёта снапшотов анализа (очередь analysis_run). */
public final class AnalysisSnapshotRunDtos {

    private AnalysisSnapshotRunDtos() {}

    public record AnalysisSnapshotRunRequest(
            String fromTs,
            String toTs,
            Integer productId,
            Integer environmentId,
            /** vm, okd или okd_container */
            String infraType,
            /** Идентификатор объекта: vm_id, okd_id или container.id. null = все в фильтре. */
            Integer objectId,
            /** Если true — игнорируем фильтры и ставим в очередь все ресурсы vm, okd и контейнеры OKD. */
            Boolean allObjects) {}

    public record AnalysisSnapshotRunResponse(int runsQueued) {}
}


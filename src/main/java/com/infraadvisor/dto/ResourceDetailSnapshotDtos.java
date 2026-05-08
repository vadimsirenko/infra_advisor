package com.infraadvisor.dto;

import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import java.time.OffsetDateTime;
import java.util.List;

/** DTO для карточки ресурса: единый источник для рекомендаций и сайзинга. */
public final class ResourceDetailSnapshotDtos {

    private ResourceDetailSnapshotDtos() {}

    /** Статус снапшота: готов или поставлен в очередь на расчёт. */
    public enum SnapshotStatus {
        READY,
        QUEUED
    }

    public record SnapshotRequest(
            String infraType,
            Integer virtualMachineId,
            Integer okdId,
            String fromTs,
            String toTs) {}

    /**
     * Ответ снапшота карточки VM/OKD.
     *
     * <p>{@code analysisFromTs} / {@code analysisToTs} — период, за который посчитан снапшот (как в {@code analysis_run}).
     * Для {@link SnapshotStatus#QUEUED} — период постановки в очередь (окно по умолчанию или явно запрошенный).
     */
    public record SnapshotResponse(
            SnapshotStatus status,
            Long runId,
            OffsetDateTime computedAt,
            String rulesVersion,
            Integer collectTargetId,
            List<ServiceRecommendation> recommendations,
            ResourceSizingRow sizingRow,
            Double loadScore,
            Boolean hasIssues,
            String analysisFromTs,
            String analysisToTs) {

        public SnapshotResponse {
            recommendations = recommendations == null ? List.of() : List.copyOf(recommendations);
        }
    }
}


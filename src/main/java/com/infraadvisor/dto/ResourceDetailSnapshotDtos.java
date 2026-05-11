package com.infraadvisor.dto;

import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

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

    /** Сработавшее правило с порядком «соревнования» (левая колонка карточки). */
    public record TriggeredRuleSnapshot(int competitionRank, ServiceRecommendation recommendation) {}

    /** Победитель по оси (правая колонка: формула и дельта по оси). */
    public record WinnerRuleSnapshot(String axis, ServiceRecommendation recommendation) {}

    /**
     * Ответ снапшота карточки VM/OKD/контейнера.
     *
     * <p>{@code analysisFromTs} / {@code analysisToTs} — период, за который посчитан снэпшот.
     *
     * <p>{@code recommendations} — тот же порядок, что и {@code triggeredRules} (плоский список рекомендаций для
     * обратной совместимости). Победители по осям сайзинга (см. {@code winnerRules}) идут в начале списка: cpu → ram →
     * disk, затем остальные сработавшие в порядке снэпшота — чтобы карточка слева и справа ссылалась на одни объекты.
     */
    public record SnapshotResponse(
            SnapshotStatus status,
            Long runId,
            Long snapshotId,
            OffsetDateTime computedAt,
            String rulesVersion,
            Integer collectTargetId,
            List<ServiceRecommendation> recommendations,
            List<TriggeredRuleSnapshot> triggeredRules,
            List<WinnerRuleSnapshot> winnerRules,
            Map<String, Double> metricContext,
            ResourceSizingRow sizingRow,
            Double loadScore,
            Boolean hasIssues,
            String analysisFromTs,
            String analysisToTs) {

        public SnapshotResponse {
            recommendations = recommendations == null ? List.of() : List.copyOf(recommendations);
            triggeredRules = triggeredRules == null ? List.of() : List.copyOf(triggeredRules);
            winnerRules = winnerRules == null ? List.of() : List.copyOf(winnerRules);
            metricContext = metricContext == null ? Map.of() : Map.copyOf(metricContext);
        }
    }
}

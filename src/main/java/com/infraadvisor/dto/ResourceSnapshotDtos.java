package com.infraadvisor.dto;

import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/** Единый снэпшот анализа по {@code collect_target_id} (таблицы {@code resource_analysis_snapshot*}). */
public final class ResourceSnapshotDtos {

    private ResourceSnapshotDtos() {}

    /** Сработавшее правило с порядковым номером «соревнования» (приоритет каталога). */
    public record RankedFiredRule(int competitionRank, ServiceRecommendation recommendation) {}

    /** Победитель по оси сайзинга (для правой колонки карточки). */
    public record WinnerRuleRow(String axis, ServiceRecommendation recommendation) {}

    /**
     * Полный снэпшот из БД: метрики, сайзинг, сработавшие и победители.
     *
     * @param snapshotId id строки {@code resource_analysis_snapshot}
     */
    public record ResourceSnapshotBundle(
            long snapshotId,
            Integer collectTargetId,
            String infraType,
            Integer virtualMachineId,
            Integer okdId,
            Integer containerId,
            Integer productId,
            Integer environmentId,
            OffsetDateTime fromTs,
            OffsetDateTime toTs,
            Map<String, Double> metricContext,
            ResourceSizingRow sizingRow,
            double loadScore,
            boolean hasIssues,
            String rulesVersion,
            OffsetDateTime analyzedAt,
            List<RankedFiredRule> firedRules,
            List<WinnerRuleRow> winnerRules) {

        public ResourceSnapshotBundle {
            firedRules = firedRules == null ? List.of() : List.copyOf(firedRules);
            winnerRules = winnerRules == null ? List.of() : List.copyOf(winnerRules);
            metricContext = metricContext == null ? Map.of() : Map.copyOf(metricContext);
        }
    }
}

package com.infraadvisor.service.analysis;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * Единое окно анализа по умолчанию (UTC): последние {@value #LOOKBACK_DAYS} суток включительно.
 *
 * <p>Используется, когда в UI нет выбора дат: снапшоты в очередь, контейнерный анализ на дашборде.
 */
public final class AnalysisWindowDefaults {

    public static final int LOOKBACK_DAYS = 30;

    private AnalysisWindowDefaults() {}

    public static Instant analyzeFromInclusiveUtc() {
        return LocalDate.now(ZoneOffset.UTC)
                .minusDays(LOOKBACK_DAYS)
                .atTime(LocalTime.MIN)
                .atOffset(ZoneOffset.UTC)
                .toInstant();
    }

    public static Instant analyzeToInclusiveUtc() {
        return LocalDate.now(ZoneOffset.UTC)
                .atTime(LocalTime.of(23, 59, 59))
                .atOffset(ZoneOffset.UTC)
                .toInstant();
    }

    public static OffsetDateTime snapshotFromInclusiveUtc() {
        return LocalDate.now(ZoneOffset.UTC)
                .minusDays(LOOKBACK_DAYS)
                .atTime(LocalTime.MIN)
                .atOffset(ZoneOffset.UTC);
    }

    public static OffsetDateTime snapshotToInclusiveUtc() {
        return LocalDate.now(ZoneOffset.UTC)
                .atTime(LocalTime.of(23, 59, 59))
                .atOffset(ZoneOffset.UTC);
    }
}

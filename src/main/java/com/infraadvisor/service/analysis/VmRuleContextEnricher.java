package com.infraadvisor.service.analysis;

import com.infraadvisor.service.analysis.AnalysisWindowAggregationLoader.WindowValue;
import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Доп. переменные для правил VM по методологии v2: ступень MemAvailable, линейный прогноз занятости диска.
 *
 * <p>Значения в тех же «каталожных» единицах, что и после деления на {@code metric_coeff} в оконном загрузчике
 * (для байтовых метрик VM обычно это МиБ).
 */
@Component
@RequiredArgsConstructor
public class VmRuleContextEnricher {

    private final JdbcTemplate jdbc;

    private static final int DISK_REGRESSION_MAX_DAYS = 30;
    private static final int DISK_FORECAST_AHEAD_DAYS = 90;

    /**
     * Порог min MemAvailable по «корзинам» total RAM (как в PROMETHEUS_RULES.yaml), в тех же единицах, что {@code VM_MEM_TOTAL}.
     */
    public record DiskRegression(double slope, double forecastY) {}

    /**
     * Линейная регрессия y по дням 0..n-1 и значение в точке {@code (n - 1) + aheadDays}.
     *
     * @return slope и прогноз; при &lt; 2 точек или вырожденной матрице — slope=0, forecast=-1
     */
    public static DiskRegression diskRegression(List<Double> y, int aheadDays) {
        if (y == null || y.size() < 2) {
            return new DiskRegression(0.0, -1.0);
        }
        int n = y.size();
        double sumX = 0, sumY = 0, sumXY = 0, sumX2 = 0;
        for (int i = 0; i < n; i++) {
            double x = i;
            double yi = y.get(i);
            sumX += x;
            sumY += yi;
            sumXY += x * yi;
            sumX2 += x * x;
        }
        double denom = n * sumX2 - sumX * sumX;
        if (Math.abs(denom) < 1e-18) {
            return new DiskRegression(0.0, -1.0);
        }
        double slope = (n * sumXY - sumX * sumY) / denom;
        double intercept = (sumY - slope * sumX) / n;
        double xLast = n - 1;
        double yForecast = intercept + slope * (xLast + aheadDays);
        return new DiskRegression(slope, yForecast > 0 ? yForecast : -1.0);
    }

    public static double memAvailFloorForTotalRam(double memTotalInUiUnits) {
        double mib = memTotalInUiUnits;
        final double b8g = 8 * 1024;
        final double b32g = 32 * 1024;
        final double b128g = 128 * 1024;
        if (mib <= b8g) {
            return 1024;
        }
        if (mib <= b32g) {
            return 2 * 1024;
        }
        if (mib <= b128g) {
            return 4 * 1024;
        }
        return 8 * 1024;
    }

    public void enrich(LocalDate endDay, int collectTargetId, Map<String, Double> ctx, Map<String, WindowValue> wctx) {
        injectMemAvailFloor(ctx, wctx);
        injectDiskForecast(endDay, collectTargetId, ctx);
    }

    private void injectMemAvailFloor(Map<String, Double> ctx, Map<String, WindowValue> wctx) {
        WindowValue tot = wctx.get("VM_MEM_TOTAL__MAX__W7");
        if (tot == null || tot.value() == null || tot.value() <= 0) {
            return;
        }
        ctx.put("T_MEM_AVAIL_MIN_EFFECTIVE", memAvailFloorForTotalRam(tot.value()));
    }

    private void injectDiskForecast(LocalDate endDay, int collectTargetId, Map<String, Double> ctx) {
        LocalDate from = endDay.minusDays(DISK_REGRESSION_MAX_DAYS - 1L);
        List<Double> y =
                jdbc.query(
                        """
                        SELECT (m.value / GREATEST(COALESCE(NULLIF(mc.metric_coeff, 0), 1), 1)) AS v
                        FROM metrics m
                        JOIN metric_catalog mc ON mc.id = m.metric_id
                        WHERE m.collect_target_id = ?
                          AND mc.code = 'VM_FS_USED'
                          AND mc.infra_type = 'vm'
                          AND m.metric_date >= ?
                          AND m.metric_date <= ?
                        ORDER BY m.metric_date
                        """,
                        ps -> {
                            ps.setInt(1, collectTargetId);
                            ps.setDate(2, Date.valueOf(from));
                            ps.setDate(3, Date.valueOf(endDay));
                        },
                        (rs, rowNum) -> rs.getDouble("v"));

        DiskRegression dr = diskRegression(y, DISK_FORECAST_AHEAD_DAYS);
        ctx.put("VM_FS_USED_REG_SLOPE", dr.slope());
        ctx.put("VM_FS_USED_LIN90_FORECAST", dr.forecastY());
    }
}

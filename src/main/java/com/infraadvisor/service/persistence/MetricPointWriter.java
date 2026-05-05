package com.infraadvisor.service.persistence;

import com.infraadvisor.service.prometheus.PrometheusResponseParser.TsValue;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.ZoneId;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Запись агрегированных точек метрик в таблицу {@code metrics} (JDBC, ON CONFLICT).
 * Вынесено из {@link com.infraadvisor.service.MetricLoadService}, чтобы разделить оркестрацию загрузки и persistence.
 */
@Service
@RequiredArgsConstructor
public class MetricPointWriter {

    private static final String UPSERT_SQL =
            """
            INSERT INTO metrics (metric_date, ts, collect_target_id, metric_id, value)
            VALUES (?, now(), ?, ?, ?)
            ON CONFLICT (metric_date, collect_target_id, metric_id)
            DO UPDATE SET value = EXCLUDED.value, ts = now()
            """;

    private final JdbcTemplate jdbc;

    /**
     * Пакетная вставка/обновление: один round-trip к драйверу на батч (эффективнее цикла {@code update}).
     *
     * @return сумма {@code int[]} из {@link JdbcTemplate#batchUpdate} (обычно по 1 на строку при успехе)
     */
    public int upsertMetrics(int collectTargetId, int metricId, List<TsValue> points) {
        if (points.isEmpty()) {
            return 0;
        }
        int[] counts =
                jdbc.batchUpdate(
                        UPSERT_SQL,
                        new BatchPreparedStatementSetter() {
                            @Override
                            public void setValues(PreparedStatement ps, int i) throws SQLException {
                                TsValue p = points.get(i);
                                // Сутки считаем в локальной TZ (как договорились в методологии).
                                Date d = Date.valueOf(p.ts().atZone(ZoneId.systemDefault()).toLocalDate());
                                ps.setDate(1, d);
                                ps.setInt(2, collectTargetId);
                                ps.setInt(3, metricId);
                                ps.setDouble(4, p.value());
                            }

                            @Override
                            public int getBatchSize() {
                                return points.size();
                            }
                        });
        int sum = 0;
        for (int c : counts) {
            sum += c;
        }
        return sum;
    }
}

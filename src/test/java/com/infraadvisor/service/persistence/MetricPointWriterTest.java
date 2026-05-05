package com.infraadvisor.service.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infraadvisor.service.prometheus.PrometheusResponseParser.TsValue;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;

/** Граница {@link MetricPointWriter}: пустой список точек не трогает БД; непустой — пакетный {@code batchUpdate}. */
@ExtendWith(MockitoExtension.class)
class MetricPointWriterTest {

    @Mock private JdbcTemplate jdbc;

    @InjectMocks private MetricPointWriter writer;

    @Test
    @DisplayName("upsertMetrics: при пустом списке точек JDBC не вызывается")
    void emptyPoints_noJdbc() {
        assertThat(writer.upsertMetrics(1, 2, List.of())).isZero();
        verify(jdbc, never()).batchUpdate(anyString(), any(BatchPreparedStatementSetter.class));
    }

    @Test
    @DisplayName("upsertMetrics: одна точка — один batchUpdate (сумма по строкам батча)")
    void singlePoint_oneUpdate() {
        when(jdbc.batchUpdate(anyString(), any(BatchPreparedStatementSetter.class)))
                .thenReturn(new int[] {1});
        List<TsValue> pts = List.of(new TsValue(Instant.parse("2026-05-01T12:00:00Z"), 42.5));
        assertThat(writer.upsertMetrics(10, 20, pts)).isEqualTo(1);
        verify(jdbc).batchUpdate(anyString(), any(BatchPreparedStatementSetter.class));
    }
}

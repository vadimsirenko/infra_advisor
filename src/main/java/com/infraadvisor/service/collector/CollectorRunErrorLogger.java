package com.infraadvisor.service.collector;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Запись строк в {@code collector_run_errors} при сбое задачи воркера.
 * Вынесено из {@link com.infraadvisor.service.CollectorRunWorker} для разгрузки класса.
 */
@Component
@RequiredArgsConstructor
public class CollectorRunErrorLogger {

    private final JdbcTemplate jdbc;

    public void saveError(
            int runId,
            int metricId,
            int collectTargetId,
            String config,
            String request,
            String response,
            String message) {
        jdbc.update(
                """
                INSERT INTO collector_run_errors(run_id, metric_id, collect_target_id, config, request, response, message)
                VALUES(?,?,?,?,?,?,?)
                """,
                runId,
                metricId,
                collectTargetId,
                config == null ? "" : config,
                request == null ? "" : request,
                response == null ? "" : response,
                message == null ? "" : message);
    }
}

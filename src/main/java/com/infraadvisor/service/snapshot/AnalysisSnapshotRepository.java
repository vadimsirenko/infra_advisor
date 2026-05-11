package com.infraadvisor.service.snapshot;

import com.infraadvisor.domain.InfraTypeCodes;
import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * Репозиторий очереди анализа {@code analysis_run} (JdbcTemplate).
 *
 * <p>Зачем отдельно от JPA: здесь удобнее писать точечные SQL по статусам и дедупликации.
 *
 * <p><b>Готовый результат анализа</b> для UI и отчётов — в {@code resource_analysis_snapshot*} (см.
 * {@link ResourceAnalysisSnapshotRepository}).
 */
@Repository
@RequiredArgsConstructor
public class AnalysisSnapshotRepository {

    private final JdbcTemplate jdbc;

    public record RunParams(
            String infraType,
            Integer okdId,
            Integer virtualMachineId,
            Integer containerId,
            Integer collectTargetId,
            Integer productId,
            Integer environmentId,
            OffsetDateTime fromTs,
            OffsetDateTime toTs) {}

    public record SnapshotSizingRow(ResourceSizingRow row, double loadScore, boolean hasRecs) {}

    public record RunRow(
            long id,
            String status,
            OffsetDateTime completedAt,
            String rulesVersion,
            Integer collectTargetId,
            Double loadScore,
            Boolean hasIssues) {}

    public Long findReadyRunId(String infraType, Integer vmId, Integer okdId, OffsetDateTime fromTs, OffsetDateTime toTs) {
        List<Long> ids =
                jdbc.query(
                        """
                        SELECT id
                        FROM analysis_run
                        WHERE status = 'success'
                          AND infra_type = ?
                          AND COALESCE(virtual_machine_id, -1) = COALESCE(?, -1)
                          AND COALESCE(okd_id, -1) = COALESCE(?, -1)
                          AND from_ts = ?
                          AND to_ts = ?
                        ORDER BY completed_at DESC NULLS LAST, id DESC
                        LIMIT 1
                        """,
                        (rs, i) -> rs.getLong(1),
                        infraType,
                        vmId,
                        okdId,
                        fromTs,
                        toTs);
        return ids.isEmpty() ? null : ids.get(0);
    }

    /** Успешный прогон сервиса-контейнера за точный период. */
    public Long findReadyRunIdOkdContainer(int containerId, OffsetDateTime fromTs, OffsetDateTime toTs) {
        List<Long> ids =
                jdbc.query(
                        """
                        SELECT id
                        FROM analysis_run
                        WHERE status = 'success'
                          AND infra_type = ?
                          AND COALESCE(container_id, -1) = COALESCE(?, -1)
                          AND from_ts = ?
                          AND to_ts = ?
                        ORDER BY completed_at DESC NULLS LAST, id DESC
                        LIMIT 1
                        """,
                        (rs, i) -> rs.getLong(1),
                        InfraTypeCodes.OKD_CONTAINER,
                        containerId,
                        fromTs,
                        toTs);
        return ids.isEmpty() ? null : ids.get(0);
    }

    /** Последний успешный снапшот для объекта (любой период). */
    public Long findLatestReadyRunId(String infraType, Integer vmId, Integer okdId) {
        List<Long> ids =
                jdbc.query(
                        """
                        SELECT id
                        FROM analysis_run
                        WHERE status = 'success'
                          AND infra_type = ?
                          AND COALESCE(virtual_machine_id, -1) = COALESCE(?, -1)
                          AND COALESCE(okd_id, -1) = COALESCE(?, -1)
                        ORDER BY completed_at DESC NULLS LAST, id DESC
                        LIMIT 1
                        """,
                        (rs, i) -> rs.getLong(1),
                        infraType,
                        vmId,
                        okdId);
        return ids.isEmpty() ? null : ids.get(0);
    }

    /** Последний успешный прогон okd_container по id сервиса (monitored_service.id в поле container_id). */
    public Long findLatestReadyRunIdOkdContainer(int containerId) {
        List<Long> ids =
                jdbc.query(
                        """
                        SELECT id
                        FROM analysis_run
                        WHERE status = 'success'
                          AND infra_type = ?
                          AND COALESCE(container_id, -1) = COALESCE(?, -1)
                        ORDER BY completed_at DESC NULLS LAST, id DESC
                        LIMIT 1
                        """,
                        (rs, i) -> rs.getLong(1),
                        InfraTypeCodes.OKD_CONTAINER,
                        containerId);
        return ids.isEmpty() ? null : ids.get(0);
    }

    public Long enqueueRunIfAbsent(
            String infraType,
            Integer vmId,
            Integer okdId,
            OffsetDateTime fromTs,
            OffsetDateTime toTs,
            Integer productId,
            Integer environmentId,
            Integer collectTargetId,
            String rulesVersion) {
        return enqueueRunInternal(
                false,
                infraType,
                vmId,
                okdId,
                null,
                fromTs,
                toTs,
                productId,
                environmentId,
                collectTargetId,
                rulesVersion);
    }

    /** Принудительно создать новый queued-run, даже если уже есть success за тот же период/объект. */
    public Long enqueueRunForce(
            String infraType,
            Integer vmId,
            Integer okdId,
            OffsetDateTime fromTs,
            OffsetDateTime toTs,
            Integer productId,
            Integer environmentId,
            Integer collectTargetId,
            String rulesVersion) {
        return enqueueRunInternal(
                true,
                infraType,
                vmId,
                okdId,
                null,
                fromTs,
                toTs,
                productId,
                environmentId,
                collectTargetId,
                rulesVersion);
    }

    /** Снапшот для сервиса-контейнера OKD (в БД — {@code container.id}). */
    public Long enqueueRunForceOkdContainer(
            int containerId,
            int collectTargetId,
            OffsetDateTime fromTs,
            OffsetDateTime toTs,
            Integer productId,
            Integer environmentId,
            String rulesVersion) {
        return enqueueRunInternal(
                true,
                InfraTypeCodes.OKD_CONTAINER,
                null,
                null,
                containerId,
                fromTs,
                toTs,
                productId,
                environmentId,
                collectTargetId,
                rulesVersion);
    }

    /**
     * Поставить расчёт okd_container в очередь, если ещё нет queued/running/success на тот же период и сервис.
     */
    public Long enqueueRunIfAbsentOkdContainer(
            int containerId,
            int collectTargetId,
            OffsetDateTime fromTs,
            OffsetDateTime toTs,
            Integer productId,
            Integer environmentId,
            String rulesVersion) {
        return enqueueRunInternal(
                false,
                InfraTypeCodes.OKD_CONTAINER,
                null,
                null,
                containerId,
                fromTs,
                toTs,
                productId,
                environmentId,
                collectTargetId,
                rulesVersion);
    }

    private Long enqueueRunInternal(
            boolean force,
            String infraType,
            Integer vmId,
            Integer okdId,
            Integer containerId,
            OffsetDateTime fromTs,
            OffsetDateTime toTs,
            Integer productId,
            Integer environmentId,
            Integer collectTargetId,
            String rulesVersion) {
        // Простейшая дедупликация: если уже есть queued/running/success на тот же ключ — возвращаем id.
        if (!force) {
            List<Long> ids =
                    jdbc.query(
                            """
                            SELECT id
                            FROM analysis_run
                            WHERE infra_type = ?
                              AND COALESCE(virtual_machine_id, -1) = COALESCE(?, -1)
                              AND COALESCE(okd_id, -1) = COALESCE(?, -1)
                              AND COALESCE(container_id, -1) = COALESCE(?, -1)
                              AND from_ts = ?
                              AND to_ts = ?
                              AND status IN ('queued','running','success')
                            ORDER BY created_at DESC, id DESC
                            LIMIT 1
                            """,
                            (rs, i) -> rs.getLong(1),
                            infraType,
                            vmId,
                            okdId,
                            containerId,
                            fromTs,
                            toTs);
            if (!ids.isEmpty()) {
                return ids.get(0);
            }
        }

        String rv = rulesVersion == null ? "" : rulesVersion;

        if (collectTargetId != null) {
            // Одна строка на collect_target_id: при конфликте обновляем очередь, не трогая идущий прогон (running).
            List<Long> upserted =
                    jdbc.query(
                            """
                            INSERT INTO analysis_run(
                              from_ts, to_ts,
                              product_id, environment_id,
                              infra_type,
                              okd_id, virtual_machine_id, container_id,
                              collect_target_id,
                              rules_version,
                              status
                            ) VALUES (?,?,?,?,?,?,?,?,?,?, 'queued')
                            ON CONFLICT (collect_target_id) WHERE collect_target_id IS NOT NULL
                            DO UPDATE SET
                              from_ts = CASE
                                WHEN analysis_run.status = 'running' THEN analysis_run.from_ts
                                ELSE EXCLUDED.from_ts END,
                              to_ts = CASE
                                WHEN analysis_run.status = 'running' THEN analysis_run.to_ts
                                ELSE EXCLUDED.to_ts END,
                              product_id = CASE
                                WHEN analysis_run.status = 'running' THEN analysis_run.product_id
                                ELSE EXCLUDED.product_id END,
                              environment_id = CASE
                                WHEN analysis_run.status = 'running' THEN analysis_run.environment_id
                                ELSE EXCLUDED.environment_id END,
                              infra_type = CASE
                                WHEN analysis_run.status = 'running' THEN analysis_run.infra_type
                                ELSE EXCLUDED.infra_type END,
                              okd_id = CASE
                                WHEN analysis_run.status = 'running' THEN analysis_run.okd_id
                                ELSE EXCLUDED.okd_id END,
                              virtual_machine_id = CASE
                                WHEN analysis_run.status = 'running' THEN analysis_run.virtual_machine_id
                                ELSE EXCLUDED.virtual_machine_id END,
                              container_id = CASE
                                WHEN analysis_run.status = 'running' THEN analysis_run.container_id
                                ELSE EXCLUDED.container_id END,
                              rules_version = CASE
                                WHEN analysis_run.status = 'running' THEN analysis_run.rules_version
                                ELSE EXCLUDED.rules_version END,
                              status = CASE
                                WHEN analysis_run.status = 'running' THEN analysis_run.status
                                ELSE 'queued' END,
                              error_message = CASE
                                WHEN analysis_run.status = 'running' THEN analysis_run.error_message
                                ELSE NULL END,
                              claimed_at = CASE
                                WHEN analysis_run.status = 'running' THEN analysis_run.claimed_at
                                ELSE NULL END,
                              completed_at = CASE
                                WHEN analysis_run.status = 'running' THEN analysis_run.completed_at
                                ELSE NULL END
                            RETURNING id
                            """,
                            (rs, i) -> rs.getLong(1),
                            fromTs,
                            toTs,
                            productId,
                            environmentId,
                            infraType,
                            okdId,
                            vmId,
                            containerId,
                            collectTargetId,
                            rv);
            return upserted.isEmpty() ? null : upserted.get(0);
        }

        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(
                con -> {
                    var ps =
                            con.prepareStatement(
                                    """
                                    INSERT INTO analysis_run(
                                      from_ts, to_ts,
                                      product_id, environment_id,
                                      infra_type,
                                      okd_id, virtual_machine_id, container_id,
                                      collect_target_id,
                                      rules_version,
                                      status
                                    ) VALUES (?,?,?,?,?,?,?,?,?,?, 'queued')
                                    """,
                                    new String[] {"id"});
                    ps.setObject(1, fromTs);
                    ps.setObject(2, toTs);
                    ps.setObject(3, productId);
                    ps.setObject(4, environmentId);
                    ps.setString(5, infraType);
                    ps.setObject(6, okdId);
                    ps.setObject(7, vmId);
                    ps.setObject(8, containerId);
                    ps.setObject(9, collectTargetId);
                    ps.setString(10, rv);
                    return ps;
                },
                kh);
        Number key = kh.getKey();
        return key == null ? null : key.longValue();
    }

    public Long claimNextQueuedRunId() {
        List<Long> ids =
                jdbc.query(
                        """
                        SELECT id, status, completed_at, rules_version, collect_target_id, NULL::float8 AS load_score, NULL::bool AS has_issues
                        FROM analysis_run
                        WHERE status = 'queued'
                        ORDER BY created_at
                        FOR UPDATE SKIP LOCKED
                        LIMIT 1
                        """,
                        (rs, i) -> rs.getLong(1));
        if (ids.isEmpty()) return null;
        long id = ids.get(0);
        jdbc.update("UPDATE analysis_run SET status='running', claimed_at=NOW() WHERE id = ?", id);
        return id;
    }

    public void markRunSuccess(long runId) {
        jdbc.update("UPDATE analysis_run SET status='success', completed_at=NOW(), error_message=NULL WHERE id = ?", runId);
    }

    public void markRunFailed(long runId, String msg) {
        jdbc.update(
                "UPDATE analysis_run SET status='failed', completed_at=NOW(), error_message=? WHERE id = ?",
                msg == null ? "" : msg,
                runId);
    }

    public RunRow loadRun(long runId) {
        List<RunRow> rows =
                jdbc.query(
                        """
                        SELECT id, status, completed_at, rules_version, collect_target_id, load_score, has_issues
                        FROM analysis_run
                        WHERE id = ?
                        """,
                        (rs, i) ->
                                new RunRow(
                                        rs.getLong(1),
                                        rs.getString(2),
                                        nullSafeODT(rs, 3),
                                        rs.getString(4),
                                        (Integer) rs.getObject(5),
                                        rs.getObject(6) == null ? null : rs.getDouble(6),
                                        (Boolean) rs.getObject(7)),
                        runId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public void updateRunComputedFields(
            long runId,
            Integer collectTargetId,
            Double loadScore,
            Boolean hasIssues,
            String rulesVersion,
            Integer productId,
            Integer environmentId) {
        jdbc.update(
                """
                UPDATE analysis_run
                SET collect_target_id = COALESCE(?, collect_target_id),
                    load_score = ?,
                    has_issues = ?,
                    rules_version = COALESCE(NULLIF(?, ''), rules_version),
                    product_id = COALESCE(?, product_id),
                    environment_id = COALESCE(?, environment_id)
                WHERE id = ?
                """,
                collectTargetId,
                loadScore,
                hasIssues,
                rulesVersion,
                productId,
                environmentId,
                runId);
    }

    public RunParams loadRunParams(long runId) {
        List<RunParams> rows =
                jdbc.query(
                        """
                        SELECT infra_type, okd_id, virtual_machine_id, container_id, collect_target_id, product_id, environment_id, from_ts, to_ts
                        FROM analysis_run
                        WHERE id = ?
                        """,
                        (rs, i) ->
                                new RunParams(
                                        rs.getString(1),
                                        (Integer) rs.getObject(2),
                                        (Integer) rs.getObject(3),
                                        (Integer) rs.getObject(4),
                                        (Integer) rs.getObject(5),
                                        (Integer) rs.getObject(6),
                                        (Integer) rs.getObject(7),
                                        readOffsetDateTime(rs, 8),
                                        readOffsetDateTime(rs, 9)),
                        runId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static OffsetDateTime nullSafeODT(ResultSet rs, int idx) {
        try {
            Object o = rs.getObject(idx);
            if (o == null) return null;
            if (o instanceof OffsetDateTime odt) return odt;
            return OffsetDateTime.parse(o.toString());
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * JDBC для TIMESTAMPTZ может вернуть {@link java.sql.Timestamp} вместо {@link OffsetDateTime}.
     * Поэтому читаем безопасно и приводим к UTC.
     */
    private static OffsetDateTime readOffsetDateTime(ResultSet rs, int idx) {
        try {
            // Современный путь (если драйвер поддерживает).
            OffsetDateTime odt = rs.getObject(idx, OffsetDateTime.class);
            if (odt != null) return odt;
        } catch (Exception ignored) {
            // fallback ниже
        }
        try {
            java.sql.Timestamp ts = rs.getTimestamp(idx);
            if (ts != null) {
                return ts.toInstant().atOffset(java.time.ZoneOffset.UTC);
            }
        } catch (Exception ignored) {
            // fallback ниже
        }
        // Последний шанс: parse from toString (может быть ISO-строка)
        return nullSafeODT(rs, idx);
    }
}


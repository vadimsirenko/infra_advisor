package com.infraadvisor.service.snapshot;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.domain.InfraTypeCodes;
import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import com.infraadvisor.util.DbJsonb;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * Репозиторий снапшотов анализа (JdbcTemplate).
 *
 * <p>Зачем отдельно от JPA: здесь много JSONB и bulk-вставок, проще и быстрее работать напрямую SQL.
 */
@Repository
@RequiredArgsConstructor
public class AnalysisSnapshotRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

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

    /** Последний успешный прогон по VM/OKD (для дашборда и «последнего» снапшота карточки). */
    public record LatestResourceRunRow(
            long runId,
            String infraType,
            Integer virtualMachineId,
            Integer okdId,
            Integer productId,
            Integer environmentId,
            Double loadScore,
            Boolean hasIssues) {}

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
                    ps.setString(10, rulesVersion == null ? "" : rulesVersion);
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

    public void replaceRunRecommendations(long runId, List<ServiceRecommendation> recs) {
        jdbc.update("DELETE FROM analysis_recommendation WHERE run_id = ?", runId);
        if (recs == null || recs.isEmpty()) return;
        for (ServiceRecommendation r : recs) {
            jdbc.update(
                    """
                    INSERT INTO analysis_recommendation(
                      run_id, recommendation_rule_id,
                      methodology_code, result_status, description,
                      confidence, coverage_days_present, coverage_days_needed,
                      prepared_formula, formula_context,
                      blocked_by, notes
                    ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                    """,
                    runId,
                    r.ruleId(),
                    safe(r.methodologyCode()),
                    safe(r.resultStatus()),
                    safe(r.description()),
                    r.confidence(),
                    r.dataDays(),
                    r.dataDaysNeeded(),
                    safe(r.formula()),
                    jsonbParam(toJson(r.formulaContext())),
                    jsonbParam(toJson(r.blockedBy() == null ? List.of() : r.blockedBy())),
                    safe(r.notes()));
        }
    }

    public void replaceRunSizing(long runId, Integer collectTargetId, ResourceSizingRow row) {
        jdbc.update("DELETE FROM analysis_sizing_delta WHERE run_id = ?", runId);
        if (row == null) return;
        jdbc.update(
                """
                INSERT INTO analysis_sizing_delta(
                  run_id, collect_target_id,
                  cpu_delta, ram_delta, hdd_delta,
                  sizing_row
                ) VALUES (?,?,?,?,?, ?)
                """,
                runId,
                collectTargetId,
                row.cpuDelta() == null ? 0.0 : row.cpuDelta(),
                row.ramDelta() == null ? 0.0 : row.ramDelta(),
                row.hddDelta() == null ? 0.0 : row.hddDelta(),
                jsonbParam(toJson(row)));
    }

    public List<ServiceRecommendation> loadRecommendations(long runId) {
        return jdbc.query(
                """
                SELECT recommendation_rule_id,
                       methodology_code,
                       result_status,
                       description,
                       prepared_formula,
                       formula_context,
                       confidence,
                       coverage_days_present,
                       coverage_days_needed,
                       blocked_by,
                       notes
                FROM analysis_recommendation
                WHERE run_id = ?
                ORDER BY recommendation_rule_id
                """,
                (rs, i) -> {
                    int ruleId = rs.getInt(1);
                    String methodology = rs.getString(2);
                    String status = rs.getString(3);
                    String desc = rs.getString(4);
                    String formula = rs.getString(5);
                    Object fctxDb = rs.getObject(6);
                    String conf = rs.getString(7);
                    int days = rs.getObject(8) == null ? 0 : rs.getInt(8);
                    int need = rs.getObject(9) == null ? 0 : rs.getInt(9);
                    Object blockedDb = rs.getObject(10);
                    String notes = rs.getString(11);
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> fctx = (List<Map<String, Object>>) (Object) DbJsonb.toJava(objectMapper, fctxDb);
                    return new ServiceRecommendation(
                            ruleId,
                            "",
                            methodology,
                            status,
                            desc,
                            formula,
                            AnalyzeDtoJson.formulaContextFromDb(fctx),
                            conf,
                            days,
                            need,
                            parseBlockedBy(blockedDb),
                            notes == null ? "" : notes);
                },
                runId);
    }

    /** Восстановить список кодов блокировок из JSONB (как при расчёте sizing на бэкенде). */
    private List<String> parseBlockedBy(Object raw) {
        if (raw == null) {
            return List.of();
        }
        try {
            Object j = DbJsonb.toJava(objectMapper, raw);
            if (j instanceof List<?> list) {
                List<String> out = new ArrayList<>();
                for (Object o : list) {
                    if (o != null) {
                        out.add(String.valueOf(o));
                    }
                }
                return out;
            }
        } catch (Exception ignored) {
            // оставляем пустым
        }
        return List.of();
    }

    public ResourceSizingRow loadSizingRow(long runId) {
        List<ResourceSizingRow> rows =
                jdbc.query(
                        """
                        SELECT sizing_row
                        FROM analysis_sizing_delta
                        WHERE run_id = ?
                        ORDER BY id DESC
                        LIMIT 1
                        """,
                        (rs, i) -> DbJsonb.toJsonNode(objectMapper, rs.getObject(1)) == null
                                ? null
                                : objectMapper.convertValue(DbJsonb.toJsonNode(objectMapper, rs.getObject(1)), ResourceSizingRow.class),
                        runId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<SnapshotSizingRow> loadLatestSizingRowsForResourceManagement(
            Integer productId,
            Integer environmentId,
            List<String> infraTypes,
            OffsetDateTime fromTs,
            OffsetDateTime toTs,
            boolean onlyWithRecommendations) {
        // Поддерживаем только VM/OKD: они уже переведены на снапшоты в карточке.
        boolean wantVm = infraTypes == null || infraTypes.isEmpty() || infraTypes.stream().anyMatch(s -> "vm".equalsIgnoreCase(String.valueOf(s)));
        boolean wantOkd = infraTypes == null || infraTypes.isEmpty() || infraTypes.stream().anyMatch(s -> "okd".equalsIgnoreCase(String.valueOf(s)));

        java.util.List<SnapshotSizingRow> out = new java.util.ArrayList<>();
        if (wantVm) {
            out.addAll(
                    jdbc.query(
                            """
                            SELECT DISTINCT ON (r.virtual_machine_id)
                                   d.sizing_row,
                                   COALESCE(r.load_score, 0.0) AS load_score,
                                   EXISTS (SELECT 1 FROM analysis_recommendation ar WHERE ar.run_id = r.id) AS has_recs
                            FROM analysis_run r
                            JOIN analysis_sizing_delta d ON d.run_id = r.id
                            WHERE r.status = 'success'
                              AND r.infra_type = 'vm'
                              AND r.virtual_machine_id IS NOT NULL
                              AND r.from_ts = ?
                              AND r.to_ts = ?
                              AND (?::int IS NULL OR r.product_id = ?::int)
                              AND (?::int IS NULL OR r.environment_id = ?::int)
                              AND (
                                ? = false
                                OR EXISTS (SELECT 1 FROM analysis_recommendation ar WHERE ar.run_id = r.id)
                              )
                            ORDER BY r.virtual_machine_id, r.completed_at DESC NULLS LAST, r.id DESC
                            """,
                            (rs, i) -> {
                                var n = DbJsonb.toJsonNode(objectMapper, rs.getObject(1));
                                ResourceSizingRow row = n == null ? null : objectMapper.convertValue(n, ResourceSizingRow.class);
                                double ls = rs.getDouble(2);
                                boolean hasRecs = rs.getBoolean(3);
                                return row == null ? null : new SnapshotSizingRow(row, ls, hasRecs);
                            },
                            fromTs,
                            toTs,
                            productId,
                            productId,
                            environmentId,
                            environmentId,
                            onlyWithRecommendations));
        }
        if (wantOkd) {
            out.addAll(
                    jdbc.query(
                            """
                            SELECT DISTINCT ON (r.okd_id)
                                   d.sizing_row,
                                   COALESCE(r.load_score, 0.0) AS load_score,
                                   EXISTS (SELECT 1 FROM analysis_recommendation ar WHERE ar.run_id = r.id) AS has_recs
                            FROM analysis_run r
                            JOIN analysis_sizing_delta d ON d.run_id = r.id
                            WHERE r.status = 'success'
                              AND r.infra_type = 'okd'
                              AND r.okd_id IS NOT NULL
                              AND r.from_ts = ?
                              AND r.to_ts = ?
                              AND (?::int IS NULL OR r.product_id = ?::int)
                              AND (?::int IS NULL OR r.environment_id = ?::int)
                              AND (
                                ? = false
                                OR EXISTS (SELECT 1 FROM analysis_recommendation ar WHERE ar.run_id = r.id)
                              )
                            ORDER BY r.okd_id, r.completed_at DESC NULLS LAST, r.id DESC
                            """,
                            (rs, i) -> {
                                var n = DbJsonb.toJsonNode(objectMapper, rs.getObject(1));
                                ResourceSizingRow row = n == null ? null : objectMapper.convertValue(n, ResourceSizingRow.class);
                                double ls = rs.getDouble(2);
                                boolean hasRecs = rs.getBoolean(3);
                                return row == null ? null : new SnapshotSizingRow(row, ls, hasRecs);
                            },
                            fromTs,
                            toTs,
                            productId,
                            productId,
                            environmentId,
                            environmentId,
                            onlyWithRecommendations));
        }
        // Убираем возможные null (если sizing_row пустой).
        return out.stream().filter(java.util.Objects::nonNull).toList();
    }

    /**
     * Как {@link #loadLatestSizingRowsForResourceManagement}, но без фильтра по периоду: берём последний успешный
     * прогон по каждой VM/namespace.
     */
    public List<SnapshotSizingRow> loadLatestSizingRowsForResourceManagementLatest(
            Integer productId,
            Integer environmentId,
            List<String> infraTypes,
            boolean onlyWithRecommendations) {
        boolean wantVm =
                infraTypes == null
                        || infraTypes.isEmpty()
                        || infraTypes.stream().anyMatch(s -> "vm".equalsIgnoreCase(String.valueOf(s)));
        boolean wantOkd =
                infraTypes == null
                        || infraTypes.isEmpty()
                        || infraTypes.stream().anyMatch(s -> "okd".equalsIgnoreCase(String.valueOf(s)));

        List<SnapshotSizingRow> out = new ArrayList<>();
        if (wantVm) {
            out.addAll(
                    jdbc.query(
                            """
                            SELECT DISTINCT ON (r.virtual_machine_id)
                                   d.sizing_row,
                                   COALESCE(r.load_score, 0.0) AS load_score,
                                   EXISTS (SELECT 1 FROM analysis_recommendation ar WHERE ar.run_id = r.id) AS has_recs
                            FROM analysis_run r
                            JOIN analysis_sizing_delta d ON d.run_id = r.id
                            WHERE r.status = 'success'
                              AND r.infra_type = 'vm'
                              AND r.virtual_machine_id IS NOT NULL
                              AND (?::int IS NULL OR r.product_id = ?::int)
                              AND (?::int IS NULL OR r.environment_id = ?::int)
                              AND (
                                ? = false
                                OR EXISTS (SELECT 1 FROM analysis_recommendation ar WHERE ar.run_id = r.id)
                              )
                            ORDER BY r.virtual_machine_id, r.completed_at DESC NULLS LAST, r.id DESC
                            """,
                            (rs, i) -> {
                                var n = DbJsonb.toJsonNode(objectMapper, rs.getObject(1));
                                ResourceSizingRow row =
                                        n == null ? null : objectMapper.convertValue(n, ResourceSizingRow.class);
                                double ls = rs.getDouble(2);
                                boolean hasRecs = rs.getBoolean(3);
                                return row == null ? null : new SnapshotSizingRow(row, ls, hasRecs);
                            },
                            productId,
                            productId,
                            environmentId,
                            environmentId,
                            onlyWithRecommendations));
        }
        if (wantOkd) {
            out.addAll(
                    jdbc.query(
                            """
                            SELECT DISTINCT ON (r.okd_id)
                                   d.sizing_row,
                                   COALESCE(r.load_score, 0.0) AS load_score,
                                   EXISTS (SELECT 1 FROM analysis_recommendation ar WHERE ar.run_id = r.id) AS has_recs
                            FROM analysis_run r
                            JOIN analysis_sizing_delta d ON d.run_id = r.id
                            WHERE r.status = 'success'
                              AND r.infra_type = 'okd'
                              AND r.okd_id IS NOT NULL
                              AND (?::int IS NULL OR r.product_id = ?::int)
                              AND (?::int IS NULL OR r.environment_id = ?::int)
                              AND (
                                ? = false
                                OR EXISTS (SELECT 1 FROM analysis_recommendation ar WHERE ar.run_id = r.id)
                              )
                            ORDER BY r.okd_id, r.completed_at DESC NULLS LAST, r.id DESC
                            """,
                            (rs, i) -> {
                                var n = DbJsonb.toJsonNode(objectMapper, rs.getObject(1));
                                ResourceSizingRow row =
                                        n == null ? null : objectMapper.convertValue(n, ResourceSizingRow.class);
                                double ls = rs.getDouble(2);
                                boolean hasRecs = rs.getBoolean(3);
                                return row == null ? null : new SnapshotSizingRow(row, ls, hasRecs);
                            },
                            productId,
                            productId,
                            environmentId,
                            environmentId,
                            onlyWithRecommendations));
        }
        return out.stream().filter(java.util.Objects::nonNull).toList();
    }

    public List<LatestResourceRunRow> findLatestSuccessRunsForVmIds(Collection<Integer> vmIds) {
        if (vmIds == null || vmIds.isEmpty()) {
            return List.of();
        }
        List<Integer> ids = vmIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        String in = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        String sql =
                """
                SELECT DISTINCT ON (r.virtual_machine_id)
                       r.id,
                       r.virtual_machine_id,
                       r.product_id,
                       r.environment_id,
                       r.load_score,
                       r.has_issues
                FROM analysis_run r
                WHERE r.status = 'success'
                  AND r.infra_type = 'vm'
                  AND r.virtual_machine_id IN ("""
                        + in
                        + """
                )
                ORDER BY r.virtual_machine_id, r.completed_at DESC NULLS LAST, r.id DESC
                """;
        Object[] args = ids.stream().map(i -> (Object) i).toArray();
        return jdbc.query(
                sql,
                (rs, i) ->
                        new LatestResourceRunRow(
                                rs.getLong(1),
                                "vm",
                                (Integer) rs.getObject(2),
                                null,
                                (Integer) rs.getObject(3),
                                (Integer) rs.getObject(4),
                                rs.getObject(5) == null ? null : rs.getDouble(5),
                                (Boolean) rs.getObject(6)),
                args);
    }

    public List<LatestResourceRunRow> findLatestSuccessRunsForOkdIds(Collection<Integer> okdIds) {
        if (okdIds == null || okdIds.isEmpty()) {
            return List.of();
        }
        List<Integer> ids = okdIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        String in = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        String sql =
                """
                SELECT DISTINCT ON (r.okd_id)
                       r.id,
                       r.okd_id,
                       r.product_id,
                       r.environment_id,
                       r.load_score,
                       r.has_issues
                FROM analysis_run r
                WHERE r.status = 'success'
                  AND r.infra_type = 'okd'
                  AND r.okd_id IN ("""
                        + in
                        + """
                )
                ORDER BY r.okd_id, r.completed_at DESC NULLS LAST, r.id DESC
                """;
        Object[] args = ids.stream().map(i -> (Object) i).toArray();
        return jdbc.query(
                sql,
                (rs, i) ->
                        new LatestResourceRunRow(
                                rs.getLong(1),
                                "okd",
                                null,
                                (Integer) rs.getObject(2),
                                (Integer) rs.getObject(3),
                                (Integer) rs.getObject(4),
                                rs.getObject(5) == null ? null : rs.getDouble(5),
                                (Boolean) rs.getObject(6)),
                args);
    }

    /** Рекомендации для нескольких прогонов (дашборд). */
    public Map<Long, List<ServiceRecommendation>> loadRecommendationsForRuns(Collection<Long> runIds) {
        if (runIds == null || runIds.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = runIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        String in = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        String sql =
                """
                SELECT run_id,
                       recommendation_rule_id,
                       methodology_code,
                       result_status,
                       description,
                       prepared_formula,
                       formula_context,
                       confidence,
                       coverage_days_present,
                       coverage_days_needed,
                       blocked_by,
                       notes
                FROM analysis_recommendation
                WHERE run_id IN ("""
                        + in
                        + ") ORDER BY run_id, recommendation_rule_id";
        Object[] args = ids.stream().map(i -> (Object) i).toArray();
        return jdbc.query(
                sql,
                rs -> {
                    Map<Long, List<ServiceRecommendation>> out = new HashMap<>();
                    while (rs.next()) {
                        long runId = rs.getLong(1);
                        int ruleId = rs.getInt(2);
                        String methodology = rs.getString(3);
                        String status = rs.getString(4);
                        String desc = rs.getString(5);
                        String formula = rs.getString(6);
                        Object fctxDb = rs.getObject(7);
                        String conf = rs.getString(8);
                        int days = rs.getObject(9) == null ? 0 : rs.getInt(9);
                        int need = rs.getObject(10) == null ? 0 : rs.getInt(10);
                        Object blockedDb = rs.getObject(11);
                        String notes = rs.getString(12);
                        @SuppressWarnings("unchecked")
                        List<Map<String, Object>> fctx =
                                (List<Map<String, Object>>) (Object) DbJsonb.toJava(objectMapper, fctxDb);
                        ServiceRecommendation rec =
                                new ServiceRecommendation(
                                        ruleId,
                                        "",
                                        methodology,
                                        status,
                                        desc,
                                        formula,
                                        AnalyzeDtoJson.formulaContextFromDb(fctx),
                                        conf,
                                        days,
                                        need,
                                        parseBlockedBy(blockedDb),
                                        notes == null ? "" : notes);
                        out.computeIfAbsent(runId, k -> new ArrayList<>()).add(rec);
                    }
                    return out;
                },
                args);
    }

    /**
     * Последняя строка сайзинга по каждому run_id (дашборд: согласовать рекомендации с дельтами).
     */
    public Map<Long, ResourceSizingRow> loadSizingRowsForRuns(Collection<Long> runIds) {
        if (runIds == null || runIds.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = runIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        String in = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        String sql =
                """
                SELECT DISTINCT ON (d.run_id) d.run_id, d.sizing_row
                FROM analysis_sizing_delta d
                WHERE d.run_id IN ("""
                        + in
                        + ") ORDER BY d.run_id, d.id DESC";
        Object[] args = ids.stream().map(i -> (Object) i).toArray();
        return jdbc.query(
                sql,
                rs -> {
                    Map<Long, ResourceSizingRow> out = new HashMap<>();
                    while (rs.next()) {
                        long runId = rs.getLong(1);
                        Object json = rs.getObject(2);
                        var n = DbJsonb.toJsonNode(objectMapper, json);
                        ResourceSizingRow row =
                                n == null ? null : objectMapper.convertValue(n, ResourceSizingRow.class);
                        if (row != null) {
                            out.put(runId, row);
                        }
                    }
                    return out;
                },
                args);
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

    private String toJson(Object o) {
        if (o == null) return "null";
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException("Не удалось сериализовать JSON для снапшота", e);
        }
    }

    /**
     * Параметр для PostgreSQL JSONB.
     *
     * <p>Почему так: в некоторых окружениях выражения вида {@code ?::jsonb} / {@code CAST(? AS jsonb)}
     * в prepared statement могут ломаться (BadSqlGrammarException). Надёжнее передать параметр как
     * {@code PGobject(type=jsonb)}.
     *
     * <p>Без зависимости compile-time на драйвер: создаём PGobject рефлексией.
     */
    private static Object jsonbParam(String json) {
        String v = json == null ? "null" : json;
        try {
            Class<?> pgObjClass = Class.forName("org.postgresql.util.PGobject");
            Object pg = pgObjClass.getDeclaredConstructor().newInstance();
            pgObjClass.getMethod("setType", String.class).invoke(pg, "jsonb");
            pgObjClass.getMethod("setValue", String.class).invoke(pg, v);
            return pg;
        } catch (Exception ignored) {
            // fallback: просто строка (может сработать, если колонка сама приведёт текст к jsonb)
            return v;
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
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

    /**
     * Вспомогалка для восстановления формула-контекста из JSONB.
     * Храним как массив объектов вида {key, value}.
     */
    static final class AnalyzeDtoJson {
        private AnalyzeDtoJson() {}

        static List<com.infraadvisor.dto.AnalyzeDtos.FormulaContextEntry> formulaContextFromDb(List<Map<String, Object>> raw) {
            if (raw == null) return List.of();
            return raw.stream()
                    .map(m -> {
                        Object k = m.get("key");
                        Object v = m.get("value");
                        double dv = 0.0;
                        if (v instanceof Number n) dv = n.doubleValue();
                        else if (v != null) {
                            try {
                                dv = Double.parseDouble(v.toString());
                            } catch (Exception ignored) {
                                dv = 0.0;
                            }
                        }
                        return new com.infraadvisor.dto.AnalyzeDtos.FormulaContextEntry(k == null ? "" : k.toString(), dv);
                    })
                    .toList();
        }
    }
}


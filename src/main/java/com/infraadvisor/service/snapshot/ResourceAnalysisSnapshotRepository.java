package com.infraadvisor.service.snapshot;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.dto.AnalyzeDtos.FormulaContextEntry;
import com.infraadvisor.dto.AnalyzeDtos.ResourceSizingRow;
import com.infraadvisor.dto.AnalyzeDtos.ServiceRecommendation;
import com.infraadvisor.dto.ResourceSnapshotDtos.RankedFiredRule;
import com.infraadvisor.dto.ResourceSnapshotDtos.ResourceSnapshotBundle;
import com.infraadvisor.dto.ResourceSnapshotDtos.WinnerRuleRow;
import com.infraadvisor.util.DbJsonb;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Единый актуальный снэпшот анализа на {@code collect_target_id}.
 *
 * <p>Очередь пересчёта — {@code analysis_run}; готовый результат для карточки, УР, дашборда и Excel — здесь.
 */
@Repository
@RequiredArgsConstructor
public class ResourceAnalysisSnapshotRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public void replaceSnapshot(
            int collectTargetId,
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
            List<ServiceRecommendation> firedOrdered,
            Map<String, ServiceRecommendation> winnersByAxis) {
        jdbc.update("DELETE FROM resource_analysis_snapshot WHERE collect_target_id = ?", collectTargetId);

        String metricJson = toJson(metricContext == null ? Map.of() : metricContext);
        String sizingJson = sizingRow == null ? "null" : toJson(sizingRow);
        double cpuD = sizingRow != null && sizingRow.cpuDelta() != null ? sizingRow.cpuDelta() : 0.0;
        double ramD = sizingRow != null && sizingRow.ramDelta() != null ? sizingRow.ramDelta() : 0.0;
        double hddD = sizingRow != null && sizingRow.hddDelta() != null ? sizingRow.hddDelta() : 0.0;

        org.springframework.jdbc.support.GeneratedKeyHolder kh = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.update(
                con -> {
                    var ps =
                            con.prepareStatement(
                                    """
                                    INSERT INTO resource_analysis_snapshot(
                                      collect_target_id, infra_type,
                                      virtual_machine_id, okd_id, container_id,
                                      product_id, environment_id,
                                      from_ts, to_ts,
                                      metric_context, sizing_row,
                                      cpu_delta, ram_delta, hdd_delta,
                                      load_score, has_issues, rules_version
                                    ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                                    """,
                                    new String[] {"id"});
                    int i = 1;
                    ps.setInt(i++, collectTargetId);
                    ps.setString(i++, normalizeInfraTypeForDb(infraType));
                    ps.setObject(i++, virtualMachineId);
                    ps.setObject(i++, okdId);
                    ps.setObject(i++, containerId);
                    ps.setObject(i++, productId);
                    ps.setObject(i++, environmentId);
                    ps.setObject(i++, fromTs);
                    ps.setObject(i++, toTs);
                    ps.setObject(i++, jsonbParam(metricJson));
                    ps.setObject(i++, jsonbParam(sizingJson));
                    ps.setDouble(i++, cpuD);
                    ps.setDouble(i++, ramD);
                    ps.setDouble(i++, hddD);
                    ps.setDouble(i++, loadScore);
                    ps.setBoolean(i++, hasIssues);
                    ps.setString(i++, rulesVersion == null ? "" : rulesVersion);
                    return ps;
                },
                kh);
        Number key = kh.getKey();
        if (key == null) {
            throw new IllegalStateException("Не удалось вставить resource_analysis_snapshot");
        }
        long snapshotId = key.longValue();

        int rank = 1;
        for (ServiceRecommendation r : firedOrdered) {
            insertRule(snapshotId, "FIRED", rank++, null, r);
        }
        if (winnersByAxis != null) {
            for (var e : winnersByAxis.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    insertRule(snapshotId, "WINNER", null, e.getKey().trim().toLowerCase(), e.getValue());
                }
            }
        }
    }

    private void insertRule(long snapshotId, String kind, Integer competitionRank, String axis, ServiceRecommendation r) {
        jdbc.update(
                """
                INSERT INTO resource_analysis_snapshot_rule(
                  snapshot_id, kind, competition_rank, axis,
                  recommendation_rule_id, methodology_code, result_status, description,
                  prepared_formula, formula_context,
                  confidence, coverage_days_present, coverage_days_needed,
                  blocked_by, notes
                ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,
                snapshotId,
                kind,
                competitionRank,
                axis,
                r.ruleId(),
                safe(r.methodologyCode()),
                safe(r.resultStatus()),
                safe(r.description()),
                safe(r.formula()),
                jsonbParam(toJson(r.formulaContext())),
                r.confidence(),
                r.dataDays(),
                r.dataDaysNeeded(),
                jsonbParam(toJson(r.blockedBy() == null ? List.of() : r.blockedBy())),
                safe(r.notes()));
    }

    public Optional<ResourceSnapshotBundle> loadBundleByCollectTargetId(int collectTargetId) {
        List<Long> ids =
                jdbc.query(
                        "SELECT id FROM resource_analysis_snapshot WHERE collect_target_id = ? ORDER BY analyzed_at DESC NULLS LAST, id DESC LIMIT 1",
                        (rs, i) -> rs.getLong(1),
                        collectTargetId);
        if (ids.isEmpty()) {
            return Optional.empty();
        }
        return loadBundleBySnapshotId(ids.get(0));
    }

    public Optional<ResourceSnapshotBundle> loadBundleBySnapshotId(long snapshotId) {
        List<ResourceSnapshotBundle> rows = loadBundlesForSnapshotIdsInOrder(List.of(snapshotId));
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /**
     * Пакетная загрузка полных снэпшотов по id (порядок в результате совпадает с порядком уникальных id из
     * {@code snapshotIdsOrdered}).
     */
    public List<ResourceSnapshotBundle> loadBundlesForSnapshotIdsInOrder(List<Long> snapshotIdsOrdered) {
        if (snapshotIdsOrdered == null || snapshotIdsOrdered.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<Long> idSet = new LinkedHashSet<>();
        for (Long id : snapshotIdsOrdered) {
            if (id != null) {
                idSet.add(id);
            }
        }
        if (idSet.isEmpty()) {
            return List.of();
        }
        List<Long> queryIds = new ArrayList<>(idSet);
        Map<Long, SnapshotHeader> headers = fetchSnapshotHeadersByIds(queryIds);
        Map<Long, List<RankedFiredRule>> firedBy = fetchFiredRulesGrouped(queryIds);
        Map<Long, List<WinnerRuleRow>> winnersBy = fetchWinnerRulesGrouped(queryIds);
        List<ResourceSnapshotBundle> out = new ArrayList<>();
        for (Long id : queryIds) {
            SnapshotHeader h = headers.get(id);
            if (h == null) {
                continue;
            }
            out.add(
                    buildBundle(
                            h,
                            firedBy.getOrDefault(id, List.of()),
                            winnersBy.getOrDefault(id, List.of())));
        }
        return out;
    }

    /** Последний снэпшот на каждую ВМ из списка (без N+1 запросов правил). */
    public Map<Integer, ResourceSnapshotBundle> loadLatestBundlesByVirtualMachineIds(List<Integer> vmIds) {
        if (vmIds == null || vmIds.isEmpty()) {
            return Map.of();
        }
        List<Integer> distinctVmIds = vmIds.stream().distinct().toList();
        String in = String.join(",", Collections.nCopies(distinctVmIds.size(), "?"));
        String sql =
                """
                SELECT DISTINCT ON (virtual_machine_id) id, virtual_machine_id
                FROM resource_analysis_snapshot
                WHERE infra_type = 'vm'
                  AND virtual_machine_id IN ("""
                        + in
                        + """
                )
                ORDER BY virtual_machine_id, analyzed_at DESC, id DESC
                """;
        List<long[]> pairs =
                jdbc.query(
                        sql,
                        (rs, i) -> new long[] {rs.getLong(1), rs.getInt(2)},
                        distinctVmIds.toArray());
        if (pairs.isEmpty()) {
            return Map.of();
        }
        List<Long> snapIds = pairs.stream().map(p -> p[0]).toList();
        Map<Long, ResourceSnapshotBundle> bySnap =
                loadBundlesForSnapshotIdsInOrder(snapIds).stream()
                        .collect(Collectors.toMap(ResourceSnapshotBundle::snapshotId, b -> b, (a, b) -> a));
        Map<Integer, ResourceSnapshotBundle> out = new HashMap<>();
        for (long[] pair : pairs) {
            ResourceSnapshotBundle b = bySnap.get(pair[0]);
            if (b != null) {
                out.put((int) pair[1], b);
            }
        }
        return out;
    }

    /** Последний снэпшот на каждый OKD из списка (без N+1 запросов правил). */
    public Map<Integer, ResourceSnapshotBundle> loadLatestBundlesByOkdIds(List<Integer> okdIds) {
        if (okdIds == null || okdIds.isEmpty()) {
            return Map.of();
        }
        List<Integer> distinctOkdIds = okdIds.stream().distinct().toList();
        String in = String.join(",", Collections.nCopies(distinctOkdIds.size(), "?"));
        String sql =
                """
                SELECT DISTINCT ON (okd_id) id, okd_id
                FROM resource_analysis_snapshot
                WHERE infra_type = 'okd'
                  AND okd_id IN ("""
                        + in
                        + """
                )
                ORDER BY okd_id, analyzed_at DESC, id DESC
                """;
        List<long[]> pairs =
                jdbc.query(
                        sql,
                        (rs, i) -> new long[] {rs.getLong(1), rs.getInt(2)},
                        distinctOkdIds.toArray());
        if (pairs.isEmpty()) {
            return Map.of();
        }
        List<Long> snapIds = pairs.stream().map(p -> p[0]).toList();
        Map<Long, ResourceSnapshotBundle> bySnap =
                loadBundlesForSnapshotIdsInOrder(snapIds).stream()
                        .collect(Collectors.toMap(ResourceSnapshotBundle::snapshotId, b -> b, (a, b) -> a));
        Map<Integer, ResourceSnapshotBundle> out = new HashMap<>();
        for (long[] pair : pairs) {
            ResourceSnapshotBundle b = bySnap.get(pair[0]);
            if (b != null) {
                out.put((int) pair[1], b);
            }
        }
        return out;
    }

    public Optional<ResourceSnapshotBundle> findLatestByVirtualMachineId(int vmId) {
        return Optional.ofNullable(loadLatestBundlesByVirtualMachineIds(List.of(vmId)).get(vmId));
    }

    /**
     * Последний снэпшот по каждому {@code collect_target_id} для контейнеров в продукте/контуре (дашборд).
     */
    public List<ResourceSnapshotBundle> loadLatestContainerBundlesForDashboard(
            int productId, int environmentId, List<String> infraTypesLower) {
        if (infraTypesLower == null || infraTypesLower.isEmpty()) {
            return List.of();
        }
        String in = String.join(",", java.util.Collections.nCopies(infraTypesLower.size(), "?"));
        List<Object> args = new ArrayList<>();
        args.addAll(infraTypesLower.stream().map(s -> (Object) s.toLowerCase()).toList());
        args.add(productId);
        args.add(environmentId);
        String sql =
                """
                SELECT DISTINCT ON (s.collect_target_id) s.id
                FROM resource_analysis_snapshot s
                WHERE s.container_id IS NOT NULL
                  AND s.infra_type IN ("""
                        + in
                        + """
                )
                  AND s.product_id = ?
                  AND s.environment_id = ?
                ORDER BY s.collect_target_id, s.analyzed_at DESC, s.id DESC
                """;
        List<Long> ids = jdbc.query(sql, (rs, i) -> rs.getLong(1), args.toArray());
        return loadBundlesForSnapshotIdsInOrder(ids);
    }

    /** ID контейнеров (container.id), для которых уже есть снэпшот в выбранном продукте/контуре. */
    public List<Integer> listContainerIdsWithSnapshot(int productId, int environmentId) {
        return jdbc.query(
                """
                SELECT DISTINCT s.container_id
                FROM resource_analysis_snapshot s
                WHERE s.container_id IS NOT NULL
                  AND s.product_id = ?
                  AND s.environment_id = ?
                """,
                (rs, i) -> rs.getInt(1),
                productId,
                environmentId);
    }

    public Optional<ResourceSnapshotBundle> findLatestByOkdId(int okdId) {
        return Optional.ofNullable(loadLatestBundlesByOkdIds(List.of(okdId)).get(okdId));
    }

    /**
     * Последний снэпшот сервиса в продукте/контуре: {@code container_id} совпадает с {@code monitored_service.id}.
     */
    public Optional<ResourceSnapshotBundle> findLatestByServiceContainer(
            int serviceId, int productId, int environmentId) {
        List<Long> ids =
                jdbc.query(
                        """
                        SELECT id FROM resource_analysis_snapshot
                        WHERE container_id = ?
                          AND product_id = ?
                          AND environment_id = ?
                        ORDER BY analyzed_at DESC NULLS LAST, id DESC
                        LIMIT 1
                        """,
                        (rs, i) -> rs.getLong(1),
                        serviceId,
                        productId,
                        environmentId);
        if (ids.isEmpty()) {
            return Optional.empty();
        }
        return loadBundleBySnapshotId(ids.get(0));
    }

    /** Заголовок снэпшота без правил (пакетное чтение). */
    private record SnapshotHeader(
            long id,
            int collectTargetId,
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
            OffsetDateTime analyzedAt) {}

    private static String normalizeInfraTypeForDb(String infraType) {
        if (infraType == null || infraType.isBlank()) {
            return "";
        }
        return infraType.trim().toLowerCase(Locale.ROOT);
    }

    private SnapshotHeader readSnapshotHeader(ResultSet rs) throws java.sql.SQLException {
        long id = rs.getLong(1);
        int ctId = rs.getInt(2);
        String infra = rs.getString(3);
        Integer vm = (Integer) rs.getObject(4);
        Integer okd = (Integer) rs.getObject(5);
        Integer container = (Integer) rs.getObject(6);
        Integer pid = (Integer) rs.getObject(7);
        Integer eid = (Integer) rs.getObject(8);
        OffsetDateTime fromTs = readOdt(rs, 9);
        OffsetDateTime toTs = readOdt(rs, 10);
        Map<String, Double> ctx = parseMetricContext(rs.getObject(11));
        ResourceSizingRow sizing = parseSizingRow(rs.getObject(12));
        double ls = rs.getObject(13) == null ? 0.0 : rs.getDouble(13);
        boolean hi = rs.getBoolean(14);
        String ver = rs.getString(15);
        OffsetDateTime analyzed = readOdt(rs, 16);
        return new SnapshotHeader(
                id, ctId, infra, vm, okd, container, pid, eid, fromTs, toTs, ctx, sizing, ls, hi, ver, analyzed);
    }

    private ResourceSnapshotBundle buildBundle(
            SnapshotHeader h, List<RankedFiredRule> fired, List<WinnerRuleRow> winners) {
        return new ResourceSnapshotBundle(
                h.id(),
                h.collectTargetId(),
                h.infraType(),
                h.virtualMachineId(),
                h.okdId(),
                h.containerId(),
                h.productId(),
                h.environmentId(),
                h.fromTs(),
                h.toTs(),
                h.metricContext(),
                h.sizingRow(),
                h.loadScore(),
                h.hasIssues(),
                h.rulesVersion(),
                h.analyzedAt(),
                fired,
                winners);
    }

    private Map<Long, SnapshotHeader> fetchSnapshotHeadersByIds(List<Long> ids) {
        String in = String.join(",", Collections.nCopies(ids.size(), "?"));
        String sql =
                """
                SELECT id, collect_target_id, infra_type,
                       virtual_machine_id, okd_id, container_id,
                       product_id, environment_id,
                       from_ts, to_ts,
                       metric_context, sizing_row,
                       load_score, has_issues, rules_version, analyzed_at
                FROM resource_analysis_snapshot
                WHERE id IN ("""
                        + in
                        + """
                )
                """;
        List<SnapshotHeader> rows =
                jdbc.query(
                        sql,
                        (rs, i) -> {
                            try {
                                return readSnapshotHeader(rs);
                            } catch (java.sql.SQLException e) {
                                throw new RuntimeException(e);
                            }
                        },
                        ids.toArray());
        return rows.stream().collect(Collectors.toMap(SnapshotHeader::id, h -> h, (a, b) -> a));
    }

    private Map<Long, List<RankedFiredRule>> fetchFiredRulesGrouped(List<Long> snapshotIds) {
        if (snapshotIds.isEmpty()) {
            return Map.of();
        }
        String in = String.join(",", Collections.nCopies(snapshotIds.size(), "?"));
        String sql =
                """
                SELECT snapshot_id, competition_rank,
                       recommendation_rule_id, methodology_code, result_status, description,
                       prepared_formula, formula_context,
                       confidence, coverage_days_present, coverage_days_needed,
                       blocked_by, notes
                FROM resource_analysis_snapshot_rule
                WHERE snapshot_id IN ("""
                        + in
                        + """
                ) AND kind = 'FIRED'
                ORDER BY snapshot_id, competition_rank
                """;
        Map<Long, List<RankedFiredRule>> out = new LinkedHashMap<>();
        jdbc.query(
                sql,
                rs -> {
                    while (rs.next()) {
                        try {
                            long sid = rs.getLong(1);
                            RankedFiredRule row =
                                    new RankedFiredRule(
                                            rs.getInt(2),
                                            mapRec(rs, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13));
                            out.computeIfAbsent(sid, k -> new ArrayList<>()).add(row);
                        } catch (java.sql.SQLException e) {
                            throw new RuntimeException(e);
                        }
                    }
                    return null;
                },
                snapshotIds.toArray());
        return out;
    }

    private Map<Long, List<WinnerRuleRow>> fetchWinnerRulesGrouped(List<Long> snapshotIds) {
        if (snapshotIds.isEmpty()) {
            return Map.of();
        }
        String in = String.join(",", Collections.nCopies(snapshotIds.size(), "?"));
        String sql =
                """
                SELECT snapshot_id, axis,
                       recommendation_rule_id, methodology_code, result_status, description,
                       prepared_formula, formula_context,
                       confidence, coverage_days_present, coverage_days_needed,
                       blocked_by, notes
                FROM resource_analysis_snapshot_rule
                WHERE snapshot_id IN ("""
                        + in
                        + """
                ) AND kind = 'WINNER'
                ORDER BY snapshot_id, axis
                """;
        Map<Long, List<WinnerRuleRow>> out = new LinkedHashMap<>();
        jdbc.query(
                sql,
                rs -> {
                    while (rs.next()) {
                        try {
                            long sid = rs.getLong(1);
                            WinnerRuleRow row =
                                    new WinnerRuleRow(
                                            rs.getString(2),
                                            mapRec(rs, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13));
                            out.computeIfAbsent(sid, k -> new ArrayList<>()).add(row);
                        } catch (java.sql.SQLException e) {
                            throw new RuntimeException(e);
                        }
                    }
                    return null;
                },
                snapshotIds.toArray());
        return out;
    }

    private ServiceRecommendation mapRec(
            ResultSet rs,
            int iRuleId,
            int iMeth,
            int iStatus,
            int iDesc,
            int iFormula,
            int iFctx,
            int iConf,
            int iDays,
            int iNeed,
            int iBlocked,
            int iNotes)
            throws java.sql.SQLException {
        int ruleId = rs.getInt(iRuleId);
        String methodology = rs.getString(iMeth);
        String status = rs.getString(iStatus);
        String desc = rs.getString(iDesc);
        String formula = rs.getString(iFormula);
        Object fctxDb = rs.getObject(iFctx);
        String conf = rs.getString(iConf);
        int days = rs.getObject(iDays) == null ? 0 : rs.getInt(iDays);
        int need = rs.getObject(iNeed) == null ? 0 : rs.getInt(iNeed);
        Object blockedDb = rs.getObject(iBlocked);
        String notes = rs.getString(iNotes);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> fctx =
                (List<Map<String, Object>>) (Object) DbJsonb.toJava(objectMapper, fctxDb);
        return new ServiceRecommendation(
                ruleId,
                "",
                methodology,
                status,
                desc,
                formula,
                formulaContextFromDb(fctx),
                conf,
                days,
                need,
                parseBlockedBy(blockedDb),
                notes == null ? "" : notes);
    }

    private static List<FormulaContextEntry> formulaContextFromDb(List<Map<String, Object>> raw) {
        if (raw == null) {
            return List.of();
        }
        return raw.stream()
                .map(m -> {
                    Object k = m.get("key");
                    Object v = m.get("value");
                    double dv = 0.0;
                    if (v instanceof Number n) {
                        dv = n.doubleValue();
                    } else if (v != null) {
                        try {
                            dv = Double.parseDouble(v.toString());
                        } catch (Exception ignored) {
                            dv = 0.0;
                        }
                    }
                    return new FormulaContextEntry(k == null ? "" : k.toString(), dv);
                })
                .toList();
    }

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
        }
        return List.of();
    }

    private Map<String, Double> parseMetricContext(Object raw) {
        if (raw == null) {
            return Map.of();
        }
        try {
            Object j = DbJsonb.toJava(objectMapper, raw);
            if (j instanceof Map<?, ?> m) {
                Map<String, Double> out = new LinkedHashMap<>();
                for (var e : m.entrySet()) {
                    if (e.getKey() == null) {
                        continue;
                    }
                    String k = e.getKey().toString();
                    Object v = e.getValue();
                    if (v instanceof Number n) {
                        double d = n.doubleValue();
                        if (Double.isFinite(d)) {
                            out.put(k, d);
                        }
                    }
                }
                return out;
            }
        } catch (Exception ignored) {
        }
        return Map.of();
    }

    private ResourceSizingRow parseSizingRow(Object raw) {
        if (raw == null) {
            return null;
        }
        try {
            var n = DbJsonb.toJsonNode(objectMapper, raw);
            return n == null ? null : objectMapper.convertValue(n, ResourceSizingRow.class);
        } catch (Exception e) {
            return null;
        }
    }

    private static OffsetDateTime readOdt(ResultSet rs, int idx) throws java.sql.SQLException {
        try {
            OffsetDateTime odt = rs.getObject(idx, OffsetDateTime.class);
            if (odt != null) {
                return odt;
            }
        } catch (Exception ignored) {
        }
        java.sql.Timestamp ts = rs.getTimestamp(idx);
        if (ts != null) {
            return ts.toInstant().atOffset(java.time.ZoneOffset.UTC);
        }
        return null;
    }

    /** Строки для таблицы «Управление ресурсами» (VM). */
    public List<AnalysisSnapshotRepository.SnapshotSizingRow> loadSizingRowsForResourceManagementVm(
            Integer productId,
            Integer environmentId,
            OffsetDateTime fromTs,
            OffsetDateTime toTs,
            boolean useLatest,
            boolean onlyWithRecommendations) {
        if (useLatest) {
            return jdbc.query(
                    """
                    SELECT DISTINCT ON (s.virtual_machine_id)
                           s.sizing_row,
                           COALESCE(s.load_score, 0.0) AS load_score,
                           EXISTS (SELECT 1 FROM resource_analysis_snapshot_rule r
                                   WHERE r.snapshot_id = s.id AND r.kind = 'FIRED') AS has_recs
                    FROM resource_analysis_snapshot s
                    WHERE s.infra_type = 'vm'
                      AND s.virtual_machine_id IS NOT NULL
                      AND (?::int IS NULL OR s.product_id = ?::int)
                      AND (?::int IS NULL OR s.environment_id = ?::int)
                      AND (
                        ?::int = 0
                        OR EXISTS (SELECT 1 FROM resource_analysis_snapshot_rule r2
                                   WHERE r2.snapshot_id = s.id AND r2.kind = 'FIRED')
                      )
                    ORDER BY s.virtual_machine_id, s.analyzed_at DESC, s.id DESC
                    """,
                    mapSizing(),
                    productId,
                    productId,
                    environmentId,
                    environmentId,
                    onlyWithRecommendations ? 1 : 0);
        }
        return jdbc.query(
                """
                SELECT DISTINCT ON (s.virtual_machine_id)
                       s.sizing_row,
                       COALESCE(s.load_score, 0.0) AS load_score,
                       EXISTS (SELECT 1 FROM resource_analysis_snapshot_rule r
                               WHERE r.snapshot_id = s.id AND r.kind = 'FIRED') AS has_recs
                FROM resource_analysis_snapshot s
                WHERE s.infra_type = 'vm'
                  AND s.virtual_machine_id IS NOT NULL
                  AND s.from_ts = ?
                  AND s.to_ts = ?
                  AND (?::int IS NULL OR s.product_id = ?::int)
                  AND (?::int IS NULL OR s.environment_id = ?::int)
                  AND (
                    ?::int = 0
                    OR EXISTS (SELECT 1 FROM resource_analysis_snapshot_rule r2
                               WHERE r2.snapshot_id = s.id AND r2.kind = 'FIRED')
                  )
                ORDER BY s.virtual_machine_id, s.analyzed_at DESC, s.id DESC
                """,
                mapSizing(),
                fromTs,
                toTs,
                productId,
                productId,
                environmentId,
                environmentId,
                onlyWithRecommendations ? 1 : 0);
    }

    /** Строки для таблицы «Управление ресурсами» (OKD namespace). */
    public List<AnalysisSnapshotRepository.SnapshotSizingRow> loadSizingRowsForResourceManagementOkd(
            Integer productId,
            Integer environmentId,
            OffsetDateTime fromTs,
            OffsetDateTime toTs,
            boolean useLatest,
            boolean onlyWithRecommendations) {
        if (useLatest) {
            return jdbc.query(
                    """
                    SELECT DISTINCT ON (s.okd_id)
                           s.sizing_row,
                           COALESCE(s.load_score, 0.0) AS load_score,
                           EXISTS (SELECT 1 FROM resource_analysis_snapshot_rule r
                                   WHERE r.snapshot_id = s.id AND r.kind = 'FIRED') AS has_recs
                    FROM resource_analysis_snapshot s
                    WHERE s.infra_type = 'okd'
                      AND s.okd_id IS NOT NULL
                      AND (?::int IS NULL OR s.product_id = ?::int)
                      AND (?::int IS NULL OR s.environment_id = ?::int)
                      AND (
                        ?::int = 0
                        OR EXISTS (SELECT 1 FROM resource_analysis_snapshot_rule r2
                                   WHERE r2.snapshot_id = s.id AND r2.kind = 'FIRED')
                      )
                    ORDER BY s.okd_id, s.analyzed_at DESC, s.id DESC
                    """,
                    mapSizing(),
                    productId,
                    productId,
                    environmentId,
                    environmentId,
                    onlyWithRecommendations ? 1 : 0);
        }
        return jdbc.query(
                """
                SELECT DISTINCT ON (s.okd_id)
                       s.sizing_row,
                       COALESCE(s.load_score, 0.0) AS load_score,
                       EXISTS (SELECT 1 FROM resource_analysis_snapshot_rule r
                               WHERE r.snapshot_id = s.id AND r.kind = 'FIRED') AS has_recs
                FROM resource_analysis_snapshot s
                WHERE s.infra_type = 'okd'
                  AND s.okd_id IS NOT NULL
                  AND s.from_ts = ?
                  AND s.to_ts = ?
                  AND (?::int IS NULL OR s.product_id = ?::int)
                  AND (?::int IS NULL OR s.environment_id = ?::int)
                  AND (
                    ?::int = 0
                    OR EXISTS (SELECT 1 FROM resource_analysis_snapshot_rule r2
                               WHERE r2.snapshot_id = s.id AND r2.kind = 'FIRED')
                  )
                ORDER BY s.okd_id, s.analyzed_at DESC, s.id DESC
                """,
                mapSizing(),
                fromTs,
                toTs,
                productId,
                productId,
                environmentId,
                environmentId,
                onlyWithRecommendations ? 1 : 0);
    }

    /** OKD / Docker / Keycloak контейнеры: одна строка на collect_target. */
    public List<AnalysisSnapshotRepository.SnapshotSizingRow> loadSizingRowsForResourceManagementContainers(
            Integer productId,
            Integer environmentId,
            OffsetDateTime fromTs,
            OffsetDateTime toTs,
            boolean useLatest,
            boolean onlyWithRecommendations,
            List<String> infraTypesLower) {
        if (infraTypesLower == null || infraTypesLower.isEmpty()) {
            return List.of();
        }
        StringBuilder in = new StringBuilder();
        for (int i = 0; i < infraTypesLower.size(); i++) {
            if (i > 0) {
                in.append(',');
            }
            in.append('?');
        }
        List<Object> args = new ArrayList<>();
        args.addAll(infraTypesLower.stream().map(s -> (Object) s.toLowerCase()).toList());
        if (useLatest) {
            String sql =
                    """
                    SELECT DISTINCT ON (s.collect_target_id)
                           s.sizing_row,
                           COALESCE(s.load_score, 0.0) AS load_score,
                           EXISTS (SELECT 1 FROM resource_analysis_snapshot_rule r
                                   WHERE r.snapshot_id = s.id AND r.kind = 'FIRED') AS has_recs
                    FROM resource_analysis_snapshot s
                    WHERE s.container_id IS NOT NULL
                      AND s.infra_type IN ("""
                            + in
                            + """
                    )
                      AND (?::int IS NULL OR s.product_id = ?::int)
                      AND (?::int IS NULL OR s.environment_id = ?::int)
                      AND (
                        ?::int = 0
                        OR EXISTS (SELECT 1 FROM resource_analysis_snapshot_rule r2
                                   WHERE r2.snapshot_id = s.id AND r2.kind = 'FIRED')
                      )
                    ORDER BY s.collect_target_id, s.analyzed_at DESC, s.id DESC
                    """;
            args.add(productId);
            args.add(productId);
            args.add(environmentId);
            args.add(environmentId);
            args.add(onlyWithRecommendations ? 1 : 0);
            return jdbc.query(sql, mapSizing(), args.toArray());
        }
        String sql =
                """
                SELECT DISTINCT ON (s.collect_target_id)
                       s.sizing_row,
                       COALESCE(s.load_score, 0.0) AS load_score,
                       EXISTS (SELECT 1 FROM resource_analysis_snapshot_rule r
                               WHERE r.snapshot_id = s.id AND r.kind = 'FIRED') AS has_recs
                FROM resource_analysis_snapshot s
                WHERE s.container_id IS NOT NULL
                  AND s.infra_type IN ("""
                        + in
                        + """
                )
                  AND s.from_ts = ?
                  AND s.to_ts = ?
                  AND (?::int IS NULL OR s.product_id = ?::int)
                  AND (?::int IS NULL OR s.environment_id = ?::int)
                  AND (
                    ?::int = 0
                    OR EXISTS (SELECT 1 FROM resource_analysis_snapshot_rule r2
                               WHERE r2.snapshot_id = s.id AND r2.kind = 'FIRED')
                  )
                ORDER BY s.collect_target_id, s.analyzed_at DESC, s.id DESC
                """;
        args.add(fromTs);
        args.add(toTs);
        args.add(productId);
        args.add(productId);
        args.add(environmentId);
        args.add(environmentId);
        args.add(onlyWithRecommendations ? 1 : 0);
        return jdbc.query(sql, mapSizing(), args.toArray());
    }

    private org.springframework.jdbc.core.RowMapper<AnalysisSnapshotRepository.SnapshotSizingRow> mapSizing() {
        return (rs, i) -> {
            var n = DbJsonb.toJsonNode(objectMapper, rs.getObject(1));
            ResourceSizingRow row = n == null ? null : objectMapper.convertValue(n, ResourceSizingRow.class);
            double ls = rs.getDouble(2);
            boolean hasRecs = rs.getBoolean(3);
            return row == null ? null : new AnalysisSnapshotRepository.SnapshotSizingRow(row, ls, hasRecs);
        };
    }

    private String toJson(Object o) {
        if (o == null) {
            return "null";
        }
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException("JSON", e);
        }
    }

    private static Object jsonbParam(String json) {
        String v = json == null ? "null" : json;
        try {
            Class<?> pgObjClass = Class.forName("org.postgresql.util.PGobject");
            Object pg = pgObjClass.getDeclaredConstructor().newInstance();
            pgObjClass.getMethod("setType", String.class).invoke(pg, "jsonb");
            pgObjClass.getMethod("setValue", String.class).invoke(pg, v);
            return pg;
        } catch (Exception ignored) {
            return v;
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}

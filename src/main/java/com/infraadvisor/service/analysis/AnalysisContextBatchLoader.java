package com.infraadvisor.service.analysis;

import com.infraadvisor.domain.InfraTypeCodes;
import java.sql.PreparedStatement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * JDBC-батчи контекста для {@code /analyze} и {@code analyze-resource}: PEC, вывод infra_type, collect_target.
 * Вынесено из {@link com.infraadvisor.service.AnalysisService}.
 */
@Service
@RequiredArgsConstructor
public class AnalysisContextBatchLoader {

    private final JdbcTemplate jdbc;

    public record PecContext(Integer productId, Integer environmentId) {}

    /**
     * Тот же алгоритм, что {@code GET /collect-target/resolve} для {@code okd_container}: по контейнеру и
     * паре продукт/контур находим единственный таргет сбора. Нужен, чтобы анализ и sizing не смешивали метрики
     * разных OKD при одном {@code container.id}.
     */
    public Integer resolveOkdContainerCollectTargetId(
            int containerId, Integer productId, Integer environmentId) {
        if (productId == null || environmentId == null) {
            return null;
        }
        Integer okdResolved =
                jdbc.query(
                                """
                                SELECT op.okd_id
                                FROM okd_pod op
                                JOIN okd o ON o.id = op.okd_id
                                JOIN product_environment pe ON pe.id = o.product_environment_id
                                WHERE op.container_id = ?
                                  AND pe.product_id = ?
                                  AND pe.environment_id = ?
                                ORDER BY op.id DESC
                                LIMIT 1
                                """,
                                (rs, i) -> (Integer) rs.getObject(1),
                                containerId,
                                productId,
                                environmentId)
                        .stream()
                        .findFirst()
                        .orElse(null);
        if (okdResolved == null) {
            return null;
        }
        return jdbc.query(
                        """
                        SELECT id FROM collect_target
                        WHERE infra_type = 'okd_container' AND okd_id = ? AND container_id = ?
                        LIMIT 1
                        """,
                        (rs, i) -> (Integer) rs.getObject(1),
                        okdResolved,
                        containerId)
                .stream()
                .findFirst()
                .orElse(null);
    }

    public Map<Integer, PecContext> loadPecContextBatch(List<Integer> serviceIds) {
        if (serviceIds.isEmpty()) {
            return Map.of();
        }
        String sql =
                """
                SELECT DISTINCT ON (p.container_id)
                       p.container_id AS container_id,
                       pec.product_id AS product_id,
                       pec.environment_id AS environment_id
                FROM okd_pod p
                JOIN okd o ON o.id = p.okd_id
                JOIN product_environment pec ON pec.id = o.product_environment_id
                WHERE p.container_id = ANY (?::int4[])
                ORDER BY p.container_id, p.id
                """;
        List<Map.Entry<Integer, PecContext>> rows =
                jdbc.query(
                        con -> {
                            PreparedStatement ps = con.prepareStatement(sql);
                            ps.setArray(1, con.createArrayOf("int4", serviceIds.toArray()));
                            return ps;
                        },
                        (rs, i) ->
                                Map.entry(
                                        rs.getInt("container_id"),
                                        new PecContext(
                                                (Integer) rs.getObject("product_id"),
                                                (Integer) rs.getObject("environment_id"))));
        Map<Integer, PecContext> out = new HashMap<>();
        for (var e : rows) {
            out.put(e.getKey(), e.getValue());
        }
        return out;
    }

    public Map<Integer, String> inferInfraTypeBatch(List<Integer> serviceIds) {
        if (serviceIds.isEmpty()) {
            return Map.of();
        }
        String sql =
                """
                SELECT DISTINCT ON (mcc.container_id)
                       mcc.container_id AS container_id,
                       mc.infra_type  AS infra_type
                FROM container_collect_config mcc
                JOIN metric_catalog mc ON mc.id = mcc.metric_id
                WHERE mcc.container_id = ANY (?::int4[])
                ORDER BY
                    mcc.container_id,
                    CASE COALESCE(mc.infra_type, '')
                        WHEN 'okd_container' THEN 0
                        WHEN 'okd'         THEN 1
                        WHEN 'vm'          THEN 2
                        WHEN 'keycloak'    THEN 3
                        ELSE 4
                    END,
                    mc.id
                """;
        List<Map.Entry<Integer, String>> rows =
                jdbc.query(
                        con -> {
                            PreparedStatement ps = con.prepareStatement(sql);
                            ps.setArray(1, con.createArrayOf("int4", serviceIds.toArray()));
                            return ps;
                        },
                        (rs, i) -> Map.entry(rs.getInt("container_id"), rs.getString("infra_type")));
        Map<Integer, String> out = new HashMap<>();
        for (var e : rows) {
            out.put(e.getKey(), e.getValue());
        }
        return out;
    }

    /** Разрешение {@code collect_target_id} для {@code analyze-resource} по {@code okd_id} или {@code virtual_machine_id}. */
    public Integer resolveCollectTargetIdForResource(String infra, Integer okdId, Integer vmId) {
        if (InfraTypeCodes.OKD.equals(infra) && okdId != null) {
            return jdbc.query(
                            "SELECT id FROM collect_target WHERE infra_type='okd' AND okd_id = ? LIMIT 1",
                            (rs, i) -> rs.getInt(1),
                            okdId)
                    .stream()
                    .findFirst()
                    .orElse(null);
        }
        if (InfraTypeCodes.VM.equals(infra) && vmId != null) {
            return jdbc.query(
                            "SELECT id FROM collect_target WHERE infra_type='vm' AND virtual_machine_id = ? LIMIT 1",
                            (rs, i) -> rs.getInt(1),
                            vmId)
                    .stream()
                    .findFirst()
                    .orElse(null);
        }
        return null;
    }
}

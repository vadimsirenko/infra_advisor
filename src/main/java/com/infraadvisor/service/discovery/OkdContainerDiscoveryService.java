package com.infraadvisor.service.discovery;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.exception.NotFoundException;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Спец-поток FIND_CONTAINERS: разбор ответа Prometheus и синхронизация container / okd_pod / collect_target / конфигов.
 * Вынесено из {@link com.infraadvisor.service.MetricLoadService}.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OkdContainerDiscoveryService {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    /** Возвращает условное число «затронутых» контейнеров (по одному на уникальный код). */
    public int discoverFromPrometheusResponse(Integer okdId, String responseBody) {
        if (okdId == null) {
            throw new IllegalArgumentException("Для спец-метрики FIND_CONTAINERS нужен okd_id");
        }

        log.info("[FIND_CONTAINERS] start okd_id={}", okdId);

        logSql(
                """
                SELECT pe.product_id
                FROM okd o
                JOIN product_environment pe ON pe.id = o.product_environment_id
                WHERE o.id = ?
                """,
                okdId);
        Integer productId =
                jdbc.query(
                                """
                                SELECT pe.product_id
                                FROM okd o
                                JOIN product_environment pe ON pe.id = o.product_environment_id
                                WHERE o.id = ?
                                """,
                                (rs, i) -> rs.getInt(1),
                                okdId)
                        .stream()
                        .findFirst()
                        .orElse(null);
        if (productId == null) {
            throw new NotFoundException("okd");
        }
        log.info("[FIND_CONTAINERS] resolved product_id={} for okd_id={}", productId, okdId);

        JsonNode root;
        try {
            root = objectMapper.readTree(responseBody);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Разбор ответа: некорректный JSON", ex);
        }
        if (!"success".equalsIgnoreCase(root.path("status").asText())) {
            throw new IllegalArgumentException("Prometheus status не success: " + root.path("status").asText());
        }
        JsonNode seriesArr = root.path("data").path("result");
        if (!seriesArr.isArray() || seriesArr.isEmpty()) {
            log.info("[FIND_CONTAINERS] empty result array (no series) for okd_id={}", okdId);
            return 0;
        }
        log.info("[FIND_CONTAINERS] series_count={}", seriesArr.size());

        Map<String, Integer> replicasByContainer = new HashMap<>();
        for (JsonNode item : seriesArr) {
            if (!item.isObject()) {
                continue;
            }
            JsonNode metric = item.path("metric");
            String container = extractContainerLabel(metric);
            if (container.isEmpty()) {
                continue;
            }
            if ("POD".equalsIgnoreCase(container)) {
                continue;
            }
            replicasByContainer.merge(container, 1, Integer::sum);
        }
        log.info("[FIND_CONTAINERS] unique_containers={} (after filtering)", replicasByContainer.size());

        int touched = 0;
        for (Map.Entry<String, Integer> e : replicasByContainer.entrySet()) {
            String containerCode = e.getKey();
            int replicas = Math.max(1, e.getValue());

            log.info("[FIND_CONTAINERS] container='{}' replicas={}", containerCode, replicas);
            int containerId = upsertContainer(productId, containerCode);
            log.info("[FIND_CONTAINERS] upsert container id={} code='{}'", containerId, containerCode);
            upsertOkdPod(okdId, containerId, replicas);
            log.info(
                    "[FIND_CONTAINERS] upsert okd_pod okd_id={} container_id={} replic_count={}",
                    okdId,
                    containerId,
                    replicas);
            int ctId = ensureCollectTargetOkdContainer(containerId, okdId);
            log.info(
                    "[FIND_CONTAINERS] ensure collect_target id={} infra=okd_container okd_id={} container_id={}",
                    ctId,
                    okdId,
                    containerId);
            ensureCollectConfigsForNewOkdContainer(containerId);
            log.info(
                    "[FIND_CONTAINERS] ensure container_collect_config okd_container metrics for container_id={}",
                    containerId);

            touched += 1;
        }
        log.info("[FIND_CONTAINERS] done touched={}", touched);
        return touched;
    }

    private static void logSql(String sql, Object... params) {
        if (log.isDebugEnabled()) {
            log.debug("[FIND_CONTAINERS][SQL] {}\n  params={}", sql.trim(), java.util.Arrays.toString(params));
        }
    }

    private static String extractContainerLabel(JsonNode metric) {
        if (metric == null || metric.isMissingNode() || metric.isNull()) {
            return "";
        }
        String[] keys = new String[] {"container", "container_name", "name", "containerName"};
        for (String k : keys) {
            String v = metric.path(k).asText("").trim();
            if (!v.isEmpty()) {
                return v;
            }
        }
        return "";
    }

    private void ensureCollectConfigsForNewOkdContainer(int containerId) {
        logSql(
                """
                INSERT INTO container_collect_config
                  (metric_id, container_id, handler_type, request_data, interval_sec, enabled)
                SELECT
                  mc.id,
                  ?,
                  mc.handler_type,
                  NULL::jsonb,
                  NULL,
                  TRUE
                FROM metric_catalog mc
                WHERE mc.handler_type = 'prometheus'
                  AND mc.infra_type = 'okd_container'
                  AND NOT EXISTS (
                    SELECT 1
                    FROM container_collect_config x
                    WHERE x.container_id = ? AND x.metric_id = mc.id
                  )
                """,
                containerId,
                containerId);
        jdbc.update(
                """
                INSERT INTO container_collect_config
                  (metric_id, container_id, handler_type, request_data, interval_sec, enabled)
                SELECT
                  mc.id,
                  ?,
                  mc.handler_type,
                  NULL::jsonb,
                  NULL,
                  TRUE
                FROM metric_catalog mc
                WHERE mc.handler_type = 'prometheus'
                  AND mc.infra_type = 'okd_container'
                  AND NOT EXISTS (
                    SELECT 1
                    FROM container_collect_config x
                    WHERE x.container_id = ? AND x.metric_id = mc.id
                  )
                """,
                containerId,
                containerId);
    }

    private int upsertContainer(int productId, String code) {
        String name = capitalizeFirst(code);
        logSql(
                """
                INSERT INTO container (product_id, code, name)
                VALUES (?, ?, ?)
                ON CONFLICT (product_id, code) DO UPDATE
                  SET name = EXCLUDED.name
                RETURNING id
                """,
                productId,
                code,
                name);
        Integer id =
                jdbc.query(
                                """
                                INSERT INTO container (product_id, code, name)
                                VALUES (?, ?, ?)
                                ON CONFLICT (product_id, code) DO UPDATE
                                  SET name = EXCLUDED.name
                                RETURNING id
                                """,
                                (rs, i) -> rs.getInt(1),
                                productId,
                                code,
                                name)
                        .stream()
                        .findFirst()
                        .orElse(null);
        if (id == null) {
            throw new IllegalStateException("Не удалось upsert container для code=" + code);
        }
        return id;
    }

    private void upsertOkdPod(int okdId, int containerId, int replicas) {
        logSql(
                """
                INSERT INTO okd_pod (okd_id, container_id, replic_count)
                VALUES (?, ?, ?)
                ON CONFLICT (okd_id, container_id)
                DO UPDATE SET replic_count = EXCLUDED.replic_count
                """,
                okdId,
                containerId,
                replicas);
        jdbc.update(
                """
                INSERT INTO okd_pod (okd_id, container_id, replic_count)
                VALUES (?, ?, ?)
                ON CONFLICT (okd_id, container_id)
                DO UPDATE SET replic_count = EXCLUDED.replic_count
                """,
                okdId,
                containerId,
                replicas);
    }

    private int ensureCollectTargetOkdContainer(int containerId, int okdId) {
        logSql(
                "SELECT id FROM collect_target WHERE infra_type='okd_container' AND okd_id = ? AND container_id = ? LIMIT 1",
                okdId,
                containerId);
        Integer existing =
                jdbc.query(
                                "SELECT id FROM collect_target WHERE infra_type='okd_container' AND okd_id = ? AND container_id = ? LIMIT 1",
                                (rs, i) -> rs.getInt(1),
                                okdId,
                                containerId)
                        .stream()
                        .findFirst()
                        .orElse(null);
        if (existing != null) {
            return existing;
        }
        logSql(
                """
                INSERT INTO collect_target (infra_type, container_id, virtual_machine_id, okd_id)
                VALUES ('okd_container', ?, NULL, ?)
                RETURNING id
                """,
                containerId,
                okdId);
        Integer id =
                jdbc.query(
                                """
                                INSERT INTO collect_target (infra_type, container_id, virtual_machine_id, okd_id)
                                VALUES ('okd_container', ?, NULL, ?)
                                RETURNING id
                                """,
                                (rs, i) -> rs.getInt(1),
                                containerId,
                                okdId)
                        .stream()
                        .findFirst()
                        .orElse(null);
        if (id == null) {
            logSql(
                    "SELECT id FROM collect_target WHERE infra_type='okd_container' AND okd_id = ? AND container_id = ? LIMIT 1",
                    okdId,
                    containerId);
            Integer retry =
                    jdbc.query(
                                    "SELECT id FROM collect_target WHERE infra_type='okd_container' AND okd_id = ? AND container_id = ? LIMIT 1",
                                    (rs, i) -> rs.getInt(1),
                                    okdId,
                                    containerId)
                            .stream()
                            .findFirst()
                            .orElse(null);
            if (retry != null) {
                return retry;
            }
            throw new IllegalStateException("Не удалось создать collect_target для container_id=" + containerId);
        }
        return id;
    }

    private static String capitalizeFirst(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return s;
        }
        char first = s.charAt(0);
        char up = Character.toUpperCase(first);
        return up + s.substring(1);
    }
}

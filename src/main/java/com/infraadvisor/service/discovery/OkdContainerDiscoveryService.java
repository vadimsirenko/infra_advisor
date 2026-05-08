package com.infraadvisor.service.discovery;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infraadvisor.exception.NotFoundException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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

        logSql("SELECT namespace FROM okd WHERE id = ?", okdId);
        String baseNamespace =
                jdbc.query(
                                "SELECT namespace FROM okd WHERE id = ?",
                                (rs, i) -> rs.getString(1),
                                okdId)
                        .stream()
                        .findFirst()
                        .orElse("");
        if (baseNamespace == null) {
            baseNamespace = "";
        }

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

        // Важно для query_range (resultType=matrix): Prometheus может вернуть ряд, который "жил" только часть окна.
        // Например, при рестарте/роллауте в 5-минутном окне можно увидеть старые pod, которых "сейчас" уже нет.
        // Чтобы replic_count был ближе к текущему числу реплик, считаем только те ряды, у которых последняя точка
        // достаточно близко к концу окна (грубо: "pod ещё живой").
        double globalLastTsSec = -1;
        for (JsonNode item : seriesArr) {
            double ts = extractLastTimestampSeconds(item);
            if (ts > globalLastTsSec) {
                globalLastTsSec = ts;
            }
        }
        // Запас по времени, чтобы не отбрасывать живые pod из-за редкого шага query_range/сборки.
        // 120 секунд хватает для типичных шагов 15-60с и коротких "дыр" в метриках.
        final double aliveLagSec = 120.0;

        Map<NsContainerKey, Set<String>> podsByNsContainer = new HashMap<>();
        for (JsonNode item : seriesArr) {
            if (!item.isObject()) {
                continue;
            }
            if (globalLastTsSec > 0) {
                double lastTs = extractLastTimestampSeconds(item);
                // Если у ряда нет values/таймштампа — не фильтруем (оставляем как раньше).
                if (lastTs > 0 && (globalLastTsSec - lastTs) > aliveLagSec) {
                    continue;
                }
            }
            JsonNode metric = item.path("metric");
            String namespace = extractNamespaceLabel(metric);
            String container = extractContainerLabel(metric);
            String pod = extractPodLabel(metric);
            if (namespace.isEmpty() || container.isEmpty() || pod.isEmpty()) {
                continue;
            }
            if (container.isEmpty()) {
                continue;
            }
            if ("POD".equalsIgnoreCase(container)) {
                continue;
            }
            NsContainerKey key = new NsContainerKey(namespace, container);
            podsByNsContainer.computeIfAbsent(key, k -> new HashSet<>()).add(pod);
        }
        log.info(
                "[FIND_CONTAINERS] ns_container_pairs={} (after filtering)",
                podsByNsContainer.size());

        int touched = 0;
        for (Map.Entry<NsContainerKey, Set<String>> e : podsByNsContainer.entrySet()) {
            NsContainerKey key = e.getKey();
            String namespace = key.namespace();
            String containerCode = key.container();
            int replicas = Math.max(1, e.getValue() == null ? 0 : e.getValue().size());

            Integer targetOkdId = resolveOkdIdByNamespace(okdId, productId, namespace, baseNamespace);
            if (targetOkdId == null) {
                log.warn(
                        "[FIND_CONTAINERS] skip container='{}': namespace='{}' не найден в БД для продукта (base_okd_id={}, base_namespace='{}')",
                        containerCode,
                        namespace,
                        okdId,
                        baseNamespace);
                continue;
            }

            log.info(
                    "[FIND_CONTAINERS] namespace='{}' container='{}' replicas={} (unique_pods={})",
                    namespace,
                    containerCode,
                    replicas,
                    e.getValue() == null ? 0 : e.getValue().size());
            int containerId = upsertContainer(productId, containerCode);
            log.info("[FIND_CONTAINERS] upsert container id={} code='{}'", containerId, containerCode);
            upsertOkdPod(targetOkdId, containerId, replicas);
            log.info(
                    "[FIND_CONTAINERS] upsert okd_pod okd_id={} container_id={} replic_count={}",
                    targetOkdId,
                    containerId,
                    replicas);
            int ctId = ensureCollectTargetOkdContainer(containerId, targetOkdId);
            log.info(
                    "[FIND_CONTAINERS] ensure collect_target id={} infra=okd_container okd_id={} container_id={}",
                    ctId,
                    targetOkdId,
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

    private static double extractLastTimestampSeconds(JsonNode item) {
        if (item == null || item.isMissingNode() || item.isNull()) {
            return -1;
        }
        JsonNode values = item.path("values");
        if (!values.isArray() || values.isEmpty()) {
            return -1;
        }
        JsonNode last = values.get(values.size() - 1);
        if (last == null || !last.isArray() || last.size() < 1) {
            return -1;
        }
        JsonNode tsNode = last.get(0);
        if (tsNode == null || tsNode.isMissingNode() || tsNode.isNull()) {
            return -1;
        }
        // Prometheus отдаёт timestamp как строку или число. Берём asDouble безопасно.
        double ts = tsNode.asDouble(-1);
        return ts;
    }

    private static String extractNamespaceLabel(JsonNode metric) {
        if (metric == null || metric.isMissingNode() || metric.isNull()) {
            return "";
        }
        String[] keys = new String[] {"namespace", "kubernetes_namespace", "ns"};
        for (String k : keys) {
            String v = metric.path(k).asText("").trim();
            if (!v.isEmpty()) {
                return v;
            }
        }
        return "";
    }

    private static String extractPodLabel(JsonNode metric) {
        if (metric == null || metric.isMissingNode() || metric.isNull()) {
            return "";
        }
        String[] keys = new String[] {"pod", "pod_name", "podName"};
        for (String k : keys) {
            String v = metric.path(k).asText("").trim();
            if (!v.isEmpty()) {
                return v;
            }
        }
        return "";
    }

    private Integer resolveOkdIdByNamespace(
            int baseOkdId, int productId, String namespace, String baseNamespace) {
        if (namespace == null || namespace.isBlank()) {
            return null;
        }
        if (Objects.equals(namespace, baseNamespace)) {
            return baseOkdId;
        }
        logSql(
                """
                SELECT o.id
                FROM okd o
                JOIN product_environment pe ON pe.id = o.product_environment_id
                WHERE pe.product_id = ?
                  AND o.namespace = ?
                ORDER BY o.id
                LIMIT 1
                """,
                productId,
                namespace);
        Integer resolved =
                jdbc.query(
                                """
                                SELECT o.id
                                FROM okd o
                                JOIN product_environment pe ON pe.id = o.product_environment_id
                                WHERE pe.product_id = ?
                                  AND o.namespace = ?
                                ORDER BY o.id
                                LIMIT 1
                                """,
                                (rs, i) -> rs.getInt(1),
                                productId,
                                namespace)
                        .stream()
                        .findFirst()
                        .orElse(null);
        return resolved;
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

    private record NsContainerKey(String namespace, String container) {}
}

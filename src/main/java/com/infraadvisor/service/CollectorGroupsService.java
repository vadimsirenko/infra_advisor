package com.infraadvisor.service;

import com.infraadvisor.dto.ApiDtos.CollectorGroupRow;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class CollectorGroupsService {

    private static final int DEFAULT_STEP_SEC = 3600;

    private final JdbcTemplate jdbc;

    /**
     * Возвращает список “групп” для планового сборщика.
     *
     * <p>Важно: это только описание группировки (для оптимизации запросов).
     * Выполнение сбора может быть как “по одному объекту”, так и “по группе” — зависит от реализации коллектора.
     */
    public List<CollectorGroupRow> listPrometheusGroups() {
        return jdbc.query(
                """
                SELECT infra_type,
                       metric_id,
                       scope_type,
                       scope_id,
                       step_sec,
                       members_count
                FROM (
                  -- OKD namespace: group by (metric_id + okd_id)
                  SELECT 'okd' AS infra_type,
                         occ.metric_id AS metric_id,
                         'okd_id' AS scope_type,
                         occ.okd_id AS scope_id,
                         COALESCE(occ.interval_sec, ?) AS step_sec,
                         1 AS members_count
                  FROM okd_collect_config occ
                  JOIN metric_catalog mc ON mc.id = occ.metric_id
                  WHERE occ.enabled = true
                    AND occ.handler_type = 'prometheus'
                    AND mc.handler_type = 'prometheus'

                  UNION ALL

                  -- OKD container: group by (metric_id + okd_id), members = count(distinct container_id)
                  SELECT 'okd_container' AS infra_type,
                         ccc.metric_id AS metric_id,
                         'okd_id' AS scope_type,
                         op.okd_id AS scope_id,
                         COALESCE(ccc.interval_sec, ?) AS step_sec,
                         COUNT(DISTINCT ccc.container_id) AS members_count
                  FROM container_collect_config ccc
                  JOIN metric_catalog mc ON mc.id = ccc.metric_id
                  JOIN okd_pod op ON op.container_id = ccc.container_id
                  WHERE ccc.enabled = true
                    AND ccc.handler_type = 'prometheus'
                    AND mc.handler_type = 'prometheus'
                    AND mc.infra_type = 'okd_container'
                  GROUP BY ccc.metric_id, op.okd_id, ccc.interval_sec

                  UNION ALL

                  -- VM: group by (metric_id + product_environment_id), members = count(distinct vm_id)
                  SELECT 'vm' AS infra_type,
                         vcc.metric_id AS metric_id,
                         'product_environment_id' AS scope_type,
                         vm.product_environment_id AS scope_id,
                         COALESCE(vcc.interval_sec, ?) AS step_sec,
                         COUNT(DISTINCT vcc.virtual_machine_id) AS members_count
                  FROM virtual_machine_collect_config vcc
                  JOIN metric_catalog mc ON mc.id = vcc.metric_id
                  JOIN virtual_machine vm ON vm.id = vcc.virtual_machine_id
                  WHERE vcc.enabled = true
                    AND vcc.handler_type = 'prometheus'
                    AND mc.handler_type = 'prometheus'
                    AND mc.infra_type = 'vm'
                  GROUP BY vcc.metric_id, vm.product_environment_id, vcc.interval_sec
                ) g
                ORDER BY infra_type, metric_id, scope_type, scope_id
                """,
                (rs, i) ->
                        new CollectorGroupRow(
                                rs.getString("infra_type"),
                                rs.getInt("metric_id"),
                                rs.getString("scope_type"),
                                rs.getInt("scope_id"),
                                rs.getInt("step_sec"),
                                rs.getInt("members_count")),
                DEFAULT_STEP_SEC,
                DEFAULT_STEP_SEC,
                DEFAULT_STEP_SEC);
    }
}


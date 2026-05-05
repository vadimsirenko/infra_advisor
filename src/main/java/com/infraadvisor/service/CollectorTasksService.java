package com.infraadvisor.service;

import com.infraadvisor.dto.ApiDtos.CollectorTaskRow;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class CollectorTasksService {

    private static final int DEFAULT_STEP_SEC = 3600;

    private final JdbcTemplate jdbc;

    /**
     * Возвращает список задач для планового сборщика (CronJob):
     *
     * <p>Только Prometheus-метрики, у которых включён конфиг (enabled=true).
     *
     * <p>Формат задачи:
     * - collect_target_id (куда пишем в metrics),
     * - metric_id (что собирать),
     * - step_sec (шаг query_range).
     */
    public List<CollectorTaskRow> listPrometheusTasks() {
        return jdbc.query(
                """
                SELECT DISTINCT t.collect_target_id, t.metric_id, t.step_sec
                FROM (
                  -- OKD namespace (infra_type=okd)
                  SELECT ct.id AS collect_target_id,
                         occ.metric_id AS metric_id,
                         COALESCE(occ.interval_sec, ?) AS step_sec
                  FROM okd_collect_config occ
                  JOIN metric_catalog mc ON mc.id = occ.metric_id
                  JOIN collect_target ct ON ct.infra_type = 'okd' AND ct.okd_id = occ.okd_id
                  WHERE occ.enabled = true
                    AND occ.handler_type = 'prometheus'
                    AND mc.handler_type = 'prometheus'

                  UNION ALL

                  -- VM (infra_type=vm)
                  SELECT ct.id AS collect_target_id,
                         vcc.metric_id AS metric_id,
                         COALESCE(vcc.interval_sec, ?) AS step_sec
                  FROM virtual_machine_collect_config vcc
                  JOIN metric_catalog mc ON mc.id = vcc.metric_id
                  JOIN collect_target ct ON ct.infra_type = 'vm' AND ct.virtual_machine_id = vcc.virtual_machine_id
                  WHERE vcc.enabled = true
                    AND vcc.handler_type = 'prometheus'
                    AND mc.handler_type = 'prometheus'

                  UNION ALL

                  -- Docker container (infra_type=docker)
                  SELECT ct.id AS collect_target_id,
                         ccc.metric_id AS metric_id,
                         COALESCE(ccc.interval_sec, ?) AS step_sec
                  FROM container_collect_config ccc
                  JOIN metric_catalog mc ON mc.id = ccc.metric_id
                  JOIN collect_target ct ON ct.infra_type = 'docker' AND ct.container_id = ccc.container_id
                  WHERE ccc.enabled = true
                    AND ccc.handler_type = 'prometheus'
                    AND mc.handler_type = 'prometheus'
                    AND mc.infra_type = 'docker'

                  UNION ALL

                  -- OKD container (infra_type=okd_container): зависит от okd_id + container_id
                  SELECT ct.id AS collect_target_id,
                         ccc.metric_id AS metric_id,
                         COALESCE(ccc.interval_sec, ?) AS step_sec
                  FROM container_collect_config ccc
                  JOIN metric_catalog mc ON mc.id = ccc.metric_id
                  JOIN okd_pod op ON op.container_id = ccc.container_id
                  JOIN collect_target ct
                    ON ct.infra_type = 'okd_container'
                   AND ct.okd_id = op.okd_id
                   AND ct.container_id = ccc.container_id
                  WHERE ccc.enabled = true
                    AND ccc.handler_type = 'prometheus'
                    AND mc.handler_type = 'prometheus'
                    AND mc.infra_type = 'okd_container'
                ) t
                ORDER BY t.collect_target_id, t.metric_id
                """,
                (rs, i) ->
                        new CollectorTaskRow(
                                rs.getInt("collect_target_id"),
                                rs.getInt("metric_id"),
                                rs.getInt("step_sec")),
                DEFAULT_STEP_SEC,
                DEFAULT_STEP_SEC,
                DEFAULT_STEP_SEC,
                DEFAULT_STEP_SEC);
    }
}


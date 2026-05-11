-- Индексы под типовые запросы: список ВМ по продукту/контуру, под по container_id,
-- массовый анализ okd_container, захват и reclaim задач collector_run_log.
-- Плюс приведение infra_type в resource_analysis_snapshot к канону из справочника (для запросов без lower()).

CREATE INDEX idx_virtual_machine_product_environment_id ON virtual_machine (product_environment_id);

CREATE INDEX idx_okd_pod_container_id_id_desc ON okd_pod (container_id, id DESC);

CREATE INDEX idx_collect_target_okd_container_by_container
  ON collect_target (container_id)
  WHERE infra_type = 'okd_container';

CREATE INDEX idx_collector_run_log_task_status_started
  ON collector_run_log (task_type, status, started_at);

CREATE INDEX idx_collector_run_log_running_claimed_at
  ON collector_run_log (claimed_at)
  WHERE status = 'running' AND claimed_at IS NOT NULL;

UPDATE resource_analysis_snapshot s
SET infra_type = it.code
FROM infra_type it
WHERE lower(s.infra_type) = lower(it.code)
  AND s.infra_type IS DISTINCT FROM it.code;

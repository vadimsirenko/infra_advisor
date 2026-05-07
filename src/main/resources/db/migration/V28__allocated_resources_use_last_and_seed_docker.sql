-- Выделенные (назначенные) ресурсы должны браться как "последнее значение в окне".
-- Это влияет на:
-- 1) SQL-агрегацию в анализе (POST /analyze, /analyze-resource) по metric_catalog.aggregation
-- 2) UI-агрегацию точек за выбранный диапазон
--
-- Почему last:
-- - лимиты/requests/квоты/размеры диска и RAM — это "конфигурация", а не "пики использования"
-- - пользователю нужно увидеть актуально назначенное значение на конец выбранного периода

-- --- OKD container: requests/limits/ephemeral limit ---------------------------
UPDATE metric_catalog
SET aggregation = 'last'
WHERE infra_type = 'okd_container'
  AND code IN ('CPU_REQUESTS', 'RAM_REQUESTS', 'CPU_LIMITS', 'RAM_LIMITS', 'FS_LIMIT');

-- --- OKD namespace: квоты (hard) ---------------------------------------------
UPDATE metric_catalog
SET aggregation = 'last'
WHERE infra_type = 'okd'
  AND code IN ('NS_QUOTA_CPU_HARD', 'NS_QUOTA_MEM_HARD', 'NS_QUOTA_STOR_HARD');

-- --- VM: выделенные ресурсы и размеры ----------------------------------------
UPDATE metric_catalog
SET aggregation = 'last'
WHERE infra_type = 'vm'
  AND code IN ('VM_VCPU_COUNT', 'VM_MEM_TOTAL', 'VM_FS_SIZE');

-- --- Docker: добавляем метрики выделенных ресурсов ---------------------------
-- В отличие от OKD, "requests" как гарантия планировщика обычно отсутствуют.
-- Берём лимиты из cAdvisor/Prometheus (container_spec_*), если они включены.
INSERT INTO metric_catalog (code, name, description, unit, infra_type, aggregation, handler_type, default_request_template)
VALUES
(
  'CPU_LIMITS',
  'Docker: CPU limit (cores)',
  'Какой максимум CPU разрешён контейнеру (лимит). Показывает "выделенный" CPU для Docker-контейнера.',
  'cores',
  'docker',
  'last',
  'prometheus',
  $${"query":"max by (container) (container_spec_cpu_quota{container=\"{container}\"} / clamp_min(container_spec_cpu_period{container=\"{container}\"}, 1))","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"container":"{container}"}},"per_timestamp_reduce":"last"}}$$::jsonb
),
(
  'RAM_LIMITS',
  'Docker: Memory limit',
  'Какой максимум памяти разрешён контейнеру (memory limit). Это "выделенная" память для Docker-контейнера.',
  'bytes',
  'docker',
  'last',
  'prometheus',
  $${"query":"max by (container) (container_spec_memory_limit_bytes{container=\"{container}\"})","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"container":"{container}"}},"per_timestamp_reduce":"last"}}$$::jsonb
),
(
  'FS_LIMIT',
  'Docker: FS limit (ephemeral)',
  'Лимит по месту на файловой системе контейнера (если метрика доступна). Если метрики нет — значение будет пустым.',
  'bytes',
  'docker',
  'last',
  'prometheus',
  $${"query":"max by (container) (container_fs_limit_bytes{container=\"{container}\"})","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"container":"{container}"}},"per_timestamp_reduce":"last"}}$$::jsonb
)
ON CONFLICT ON CONSTRAINT uq_metric_catalog_code_infra DO NOTHING;


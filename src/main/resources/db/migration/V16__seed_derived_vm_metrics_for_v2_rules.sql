-- Derived/инвентарные метрики для правил методологии v2 (суточная модель).
-- Нужны, чтобы формулы могли ссылаться на коды метрик, а не на выражения.

INSERT INTO metric_catalog (code, name, description, unit, infra_type, aggregation, handler_type, default_request_template)
VALUES
(
  'VM_VCPU_COUNT',
  'VM: vCPU count',
  'Methodology v2 / PROMETHEUS_RULES.yaml — кол-во vCPU (ядер), как видит ОС. Считаем через node_cpu_seconds_total (кол-во уникальных cpu). Используется для нормализации CPU и load.',
  'count',
  'vm',
  'max',
  'prometheus',
  $${"query":"count by (instance) (count by (cpu, instance) (node_cpu_seconds_total{instance=\"{hostname}:{node-exporter-port}\"}))","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"instance":"{hostname}:{node-exporter-port}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'VM_MEM_USED',
  'VM: Memory used (derived)',
  'Derived: MemTotal - MemAvailable. Нужна для правил rightsizing RAM (пик за окно).',
  'bytes',
  'vm',
  'max',
  'prometheus',
  $${"query":"node_memory_MemTotal_bytes{instance=\"{hostname}:{node-exporter-port}\"} - node_memory_MemAvailable_bytes{instance=\"{hostname}:{node-exporter-port}\"}","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"instance":"{hostname}:{node-exporter-port}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'VM_FS_USED',
  'VM: Filesystem used bytes (derived, /)',
  'Derived: filesystem_size - filesystem_avail. Нужна для правил по диску (заполненность, пик за окно).',
  'bytes',
  'vm',
  'max',
  'prometheus',
  $${"query":"node_filesystem_size_bytes{instance=\"{hostname}:{node-exporter-port}\",mountpoint=\"/\",fstype!~\"tmpfs|overlay\"} - node_filesystem_avail_bytes{instance=\"{hostname}:{node-exporter-port}\",mountpoint=\"/\",fstype!~\"tmpfs|overlay\"}","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"instance":"{hostname}:{node-exporter-port}"}},"per_timestamp_reduce":"max"}}$$::jsonb
)
ON CONFLICT ON CONSTRAINT uq_metric_catalog_code_infra DO NOTHING;

-- Делитель для байтовых derived-метрик (МиБ) — чтобы в формулах и UI были «человеческие» числа.
UPDATE metric_catalog SET metric_coeff = 1048576 WHERE code IN ('VM_MEM_USED','VM_FS_USED') AND infra_type = 'vm';


-- Дополнение каталога метрик под docs/METHODOLOGY/METHODOLOGY.v2.md.
--
-- Принцип: добавляем только те метрики, которых не хватает в текущем metric_catalog,
-- при этом считаем "по всем device суммарно" (без выбора конкретного диска/интерфейса в UI).

INSERT INTO metric_catalog (code, name, description, unit, infra_type, aggregation, handler_type, default_request_template)
VALUES
(
  'NS_QUOTA_STOR_USED',
  'OKD: ResourceQuota storage used',
  'Methodology v2 §7.2 — kube_resourcequota type=used requests.storage (storage квота namespace)',
  'bytes',
  'okd',
  'max',
  'prometheus',
  $${"query":"sum(kube_resourcequota{namespace=\"{namespace}\",type=\"used\",resource=\"requests.storage\"})","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"all"},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'NS_QUOTA_STOR_HARD',
  'OKD: ResourceQuota storage hard',
  'Methodology v2 §7.2 — kube_resourcequota type=hard requests.storage (storage квота namespace)',
  'bytes',
  'okd',
  'max',
  'prometheus',
  $${"query":"sum(kube_resourcequota{namespace=\"{namespace}\",type=\"hard\",resource=\"requests.storage\"})","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"all"},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'VM_SWAP_IN',
  'VM: Swap in rate (pswpin)',
  'Methodology v2 §7.1 — node_vmstat_pswpin (paging/swap), rate[5m]',
  'B/s',
  'vm',
  'max',
  'prometheus',
  $${"query":"rate(node_vmstat_pswpin{instance=\"{hostname}:{node-exporter-port}\"}[5m])","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"instance":"{hostname}:{node-exporter-port}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'VM_FS_SIZE',
  'VM: Filesystem size bytes (/)',
  'Methodology v2 §7.1 — node_filesystem_size_bytes (нужна для derived fs_used_bytes и оценки headroom)',
  'bytes',
  'vm',
  'max',
  'prometheus',
  $${"query":"node_filesystem_size_bytes{instance=\"{hostname}:{node-exporter-port}\",mountpoint=\"/\",fstype!~\"tmpfs|overlay\"}","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"instance":"{hostname}:{node-exporter-port}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'VM_DISK_READ_LAT',
  'VM: Disk read latency (avg, all devices)',
  'Methodology v2 §7.1 — read latency = rate(read_time) / rate(reads_completed) (суммарно по всем device)',
  's/op',
  'vm',
  'max',
  'prometheus',
  $${"query":"sum by (instance) (rate(node_disk_read_time_seconds_total{instance=\"{hostname}:{node-exporter-port}\"}[5m])) / clamp_min(sum by (instance) (rate(node_disk_reads_completed_total{instance=\"{hostname}:{node-exporter-port}\"}[5m])), 0.001)","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"instance":"{hostname}:{node-exporter-port}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'VM_DISK_WRITE_LAT',
  'VM: Disk write latency (avg, all devices)',
  'Methodology v2 §7.1 — write latency = rate(write_time) / rate(writes_completed) (суммарно по всем device)',
  's/op',
  'vm',
  'max',
  'prometheus',
  $${"query":"sum by (instance) (rate(node_disk_write_time_seconds_total{instance=\"{hostname}:{node-exporter-port}\"}[5m])) / clamp_min(sum by (instance) (rate(node_disk_writes_completed_total{instance=\"{hostname}:{node-exporter-port}\"}[5m])), 0.001)","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"instance":"{hostname}:{node-exporter-port}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'VM_NET_ERR_DROP',
  'VM: Network drops+errors (rate, all interfaces)',
  'Methodology v2 §7.1 — network drops/errors (суммарно, без lo)',
  'count/s',
  'vm',
  'max',
  'prometheus',
  $${"query":"sum by (instance) (rate(node_network_receive_drop_total{instance=\"{hostname}:{node-exporter-port}\",device!~\"lo\"}[5m]) + rate(node_network_transmit_drop_total{instance=\"{hostname}:{node-exporter-port}\",device!~\"lo\"}[5m]) + rate(node_network_receive_errs_total{instance=\"{hostname}:{node-exporter-port}\",device!~\"lo\"}[5m]) + rate(node_network_transmit_errs_total{instance=\"{hostname}:{node-exporter-port}\",device!~\"lo\"}[5m]))","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"instance":"{hostname}:{node-exporter-port}"}},"per_timestamp_reduce":"max"}}$$::jsonb
)
ON CONFLICT ON CONSTRAINT uq_metric_catalog_code_infra DO NOTHING;

-- Делитель для байтовых метрик (МиБ) — как в V7.
UPDATE metric_catalog SET metric_coeff = 1048576 WHERE code IN ('NS_QUOTA_STOR_USED','NS_QUOTA_STOR_HARD') AND infra_type = 'okd';
UPDATE metric_catalog SET metric_coeff = 1048576 WHERE code = 'VM_FS_SIZE' AND infra_type = 'vm';


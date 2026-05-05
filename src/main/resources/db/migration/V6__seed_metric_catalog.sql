-- Сид каталога metric_catalog (шаблоны Prometheus / Keycloak).
-- Требует infra_type, aggregation_policy, handler_type из V5.

-- --- metric_catalog: Methodology.md §7.1 (VM), §7.2 (namespace quota), §7.3 (OKD container), Keycloak
-- default_request_template: Prometheus — "query" + "response_parse" (docs/prometheus-templates-catalog.md, SPEC G).
-- Keycloak — event_type / url_template. Плейсхолдеры: {namespace}, {container}, {hostname}, {node-exporter-port}.

INSERT INTO metric_catalog (code, name, description, unit, infra_type, aggregation, handler_type, default_request_template) VALUES
(
  'CPU_USAGE',
  'OKD: CPU usage (cores)',
  'Methodology §7.3 — container_cpu_usage_seconds_total, rate[5m]',
  'cores',
  'okd_container',
  'max',
  'prometheus',
  $${"query":"sum by (namespace,pod,container) (rate(container_cpu_usage_seconds_total{namespace=\"{namespace}\",container!=\"\",container=\"{container}\"}[5m]))","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"namespace":"{namespace}","container":"{container}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'FIND_CONTAINERS',
  'OKD: Discover containers by namespace (pods)',
  'Special: query per (namespace,pod,container) without container filter. Used to form container list and update okd_pod.replic_count. Does not write to metrics.',
  'cores',
  'okd',
  'max',
  'prometheus',
  $${"query":"sum by (namespace,pod,container) (rate(container_cpu_usage_seconds_total{namespace=\"{namespace}\",container!=\"\"}[5m]))","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"all"},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'CPU_THROTTLE',
  'OKD: CPU throttling (CFS throttled, rate[5m])',
  'Methodology §7.3 — container_cpu_cfs_throttled_seconds_total',
  's/s',
  'okd_container',
  'max',
  'prometheus',
  $${"query":"sum by (namespace,pod,container) (rate(container_cpu_cfs_throttled_seconds_total{namespace=\"{namespace}\",container!=\"\",container=\"{container}\"}[5m]))","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"namespace":"{namespace}","container":"{container}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'RAM_USAGE',
  'OKD: Memory working set',
  'Methodology §7.3 — container_memory_working_set_bytes',
  'bytes',
  'okd_container',
  'max',
  'prometheus',
  $${"query":"sum by (namespace,pod,container) (container_memory_working_set_bytes{namespace=\"{namespace}\",container!=\"\",container=\"{container}\"})","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"namespace":"{namespace}","container":"{container}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'RESTARTS',
  'OKD: Container restarts (per 1d increase)',
  'Methodology §7.3 — kube_pod_container_status_restarts_total по namespace',
  'count',
  'okd_container',
  'max',
  'prometheus',
  $${"query":"sum by (namespace,pod,container) (increase(kube_pod_container_status_restarts_total{namespace=\"{namespace}\",container=\"{container}\"}[1d]))","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"namespace":"{namespace}","container":"{container}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'CPU_REQUESTS',
  'OKD: CPU requests (kube-state)',
  'Methodology §7.3 — kube_pod_container_resource_requests resource=cpu',
  'cores',
  'okd_container',
  'max',
  'prometheus',
  $${"query":"sum by (namespace,pod,container) (kube_pod_container_resource_requests{namespace=\"{namespace}\",container=\"{container}\",resource=\"cpu\"})","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"namespace":"{namespace}","container":"{container}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'RAM_REQUESTS',
  'OKD: Memory requests',
  'Methodology §7.3 — kube_pod_container_resource_requests resource=memory',
  'bytes',
  'okd_container',
  'max',
  'prometheus',
  $${"query":"sum by (namespace,pod,container) (kube_pod_container_resource_requests{namespace=\"{namespace}\",container=\"{container}\",resource=\"memory\"})","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"namespace":"{namespace}","container":"{container}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'CPU_LIMITS',
  'OKD: CPU limits',
  'Methodology §7.3 — kube_pod_container_resource_limits resource=cpu',
  'cores',
  'okd_container',
  'max',
  'prometheus',
  $${"query":"sum by (namespace,pod,container) (kube_pod_container_resource_limits{namespace=\"{namespace}\",container=\"{container}\",resource=\"cpu\"})","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"namespace":"{namespace}","container":"{container}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'RAM_LIMITS',
  'OKD: Memory limits',
  'Methodology §7.3 — kube_pod_container_resource_limits resource=memory',
  'bytes',
  'okd_container',
  'max',
  'prometheus',
  $${"query":"sum by (namespace,pod,container) (kube_pod_container_resource_limits{namespace=\"{namespace}\",container=\"{container}\",resource=\"memory\"})","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"namespace":"{namespace}","container":"{container}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'FS_USAGE',
  'OKD: Ephemeral FS usage (container FS)',
  'Methodology §7.3 — container_fs_usage_bytes',
  'bytes',
  'okd_container',
  'max',
  'prometheus',
  $${"query":"sum by (namespace,pod,container) (container_fs_usage_bytes{namespace=\"{namespace}\",container!=\"\",container=\"{container}\"})","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"namespace":"{namespace}","container":"{container}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'FS_LIMIT',
  'OKD: Ephemeral FS limit',
  'Methodology §7.3 — container_fs_limit_bytes',
  'bytes',
  'okd_container',
  'max',
  'prometheus',
  $${"query":"sum by (namespace,pod,container) (container_fs_limit_bytes{namespace=\"{namespace}\",container!=\"\",container=\"{container}\"})","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"namespace":"{namespace}","container":"{container}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'NS_QUOTA_CPU_USED',
  'OKD: ResourceQuota CPU used',
  'Methodology §7.2 — kube_resourcequota type=used limits.cpu',
  'cores',
  'okd',
  'max',
  'prometheus',
  $${"query":"sum(kube_resourcequota{namespace=\"{namespace}\",type=\"used\",resource=\"limits.cpu\"})","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"all"},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'NS_QUOTA_CPU_HARD',
  'OKD: ResourceQuota CPU hard',
  'Methodology §7.2 — kube_resourcequota type=hard limits.cpu',
  'cores',
  'okd',
  'max',
  'prometheus',
  $${"query":"sum(kube_resourcequota{namespace=\"{namespace}\",type=\"hard\",resource=\"limits.cpu\"})","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"all"},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'NS_QUOTA_MEM_USED',
  'OKD: ResourceQuota memory used',
  'Methodology §7.2',
  'bytes',
  'okd',
  'max',
  'prometheus',
  $${"query":"sum(kube_resourcequota{namespace=\"{namespace}\",type=\"used\",resource=\"limits.memory\"})","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"all"},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'NS_QUOTA_MEM_HARD',
  'OKD: ResourceQuota memory hard',
  'Methodology §7.2',
  'bytes',
  'okd',
  'max',
  'prometheus',
  $${"query":"sum(kube_resourcequota{namespace=\"{namespace}\",type=\"hard\",resource=\"limits.memory\"})","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"all"},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'VM_CPU_CORES',
  'VM: CPU non-idle (cores)',
  'Methodology §7.1 — node_cpu_seconds_total rate[5m]',
  'cores',
  'vm',
  'max',
  'prometheus',
  $${"query":"sum by (instance) (rate(node_cpu_seconds_total{instance=\"{hostname}:{node-exporter-port}\",mode!=\"idle\"}[5m]))","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"instance":"{hostname}:{node-exporter-port}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'VM_LOAD5',
  'VM: Load average 5m',
  'Methodology §7.1 — node_load5',
  'load',
  'vm',
  'max',
  'prometheus',
  $${"query":"node_load5{instance=\"{hostname}:{node-exporter-port}\"}","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"instance":"{hostname}:{node-exporter-port}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'VM_CPU_STEAL',
  'VM: CPU steal (cores)',
  'Methodology §7.1 — mode=steal',
  'cores',
  'vm',
  'max',
  'prometheus',
  $${"query":"sum by (instance) (rate(node_cpu_seconds_total{instance=\"{hostname}:{node-exporter-port}\",mode=\"steal\"}[5m]))","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"instance":"{hostname}:{node-exporter-port}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'VM_MEM_TOTAL',
  'VM: Memory total',
  'Methodology §7.1 — node_memory_MemTotal_bytes',
  'bytes',
  'vm',
  'max',
  'prometheus',
  $${"query":"node_memory_MemTotal_bytes{instance=\"{hostname}:{node-exporter-port}\"}","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"instance":"{hostname}:{node-exporter-port}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'VM_MEM_AVAIL',
  'VM: Memory available',
  'Methodology §7.1 — node_memory_MemAvailable_bytes',
  'bytes',
  'vm',
  'min',
  'prometheus',
  $${"query":"node_memory_MemAvailable_bytes{instance=\"{hostname}:{node-exporter-port}\"}","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"instance":"{hostname}:{node-exporter-port}"}},"per_timestamp_reduce":"min"}}$$::jsonb
),
(
  'VM_SWAP_OUT',
  'VM: Swap out rate (pswpout)',
  'Methodology §7.1',
  'B/s',
  'vm',
  'max',
  'prometheus',
  $${"query":"rate(node_vmstat_pswpout{instance=\"{hostname}:{node-exporter-port}\"}[5m])","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"instance":"{hostname}:{node-exporter-port}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'VM_FS_AVAIL',
  'VM: Filesystem free bytes (/)',
  'Methodology §7.1',
  'bytes',
  'vm',
  'min',
  'prometheus',
  $${"query":"node_filesystem_avail_bytes{instance=\"{hostname}:{node-exporter-port}\",mountpoint=\"/\",fstype!~\"tmpfs|overlay\"}","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"instance":"{hostname}:{node-exporter-port}"}},"per_timestamp_reduce":"min"}}$$::jsonb
),
(
  'VM_FS_INODES',
  'VM: Filesystem free inodes (/)',
  'Methodology §7.1',
  'count',
  'vm',
  'min',
  'prometheus',
  $${"query":"node_filesystem_files_free{instance=\"{hostname}:{node-exporter-port}\",mountpoint=\"/\"}","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"instance":"{hostname}:{node-exporter-port}"}},"per_timestamp_reduce":"min"}}$$::jsonb
),
(
  'VM_DISK_BUSY',
  'VM: Disk IO time (rate)',
  'Methodology §7.1 — node_disk_io_time_seconds_total',
  'ratio',
  'vm',
  'max',
  'prometheus',
  $${"query":"sum by (instance) (rate(node_disk_io_time_seconds_total{instance=\"{hostname}:{node-exporter-port}\"}[5m]))","response_parse":{"format":"prometheus_api_v1","result_kind":"matrix","series":{"mode":"label_match","label_match":{"instance":"{hostname}:{node-exporter-port}"}},"per_timestamp_reduce":"max"}}$$::jsonb
),
(
  'KC_LOGIN',
  'Keycloak: входы (LOGIN)',
  'Methodology / SPEC — events API',
  'count',
  'keycloak',
  'max',
  'keycloak',
  $${"event_type": "LOGIN", "url_template": "/admin/realms/{realm}/events"}$$::jsonb
),
(
  'KC_LOGOUT',
  'Keycloak: выходы (LOGOUT)',
  'Keycloak — events',
  'count',
  'keycloak',
  'max',
  'keycloak',
  $${"event_type": "LOGOUT", "url_template": "/admin/realms/{realm}/events"}$$::jsonb
),
(
  'KC_LOGIN_ERROR',
  'Keycloak: ошибки входа (LOGIN_ERROR)',
  'Keycloak — events',
  'count',
  'keycloak',
  'max',
  'keycloak',
  $${"event_type": "LOGIN_ERROR", "url_template": "/admin/realms/{realm}/events"}$$::jsonb
);

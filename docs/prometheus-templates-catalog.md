# Каталог шаблонов Prometheus (`default_request_template`) + `response_parse`

Навигация:

- оглавление документации: `INDEX.md`
- архитектура: `ARCHITECTURE.md` (поток `POST /metric/load`)

Плейсхолдеры при загрузке: `{namespace}`, `{container}`, `{hostname}` (для VM — host/ip из БД), `{node-exporter-port}` (порт node-exporter, по умолчанию из `NODE_EXPORTER_PORT`). Для VM значение в `instance` формируется как `{hostname}:{node-exporter-port}`.

---

## Семейство `vm` (общий `response_parse`)

Один ряд на `instance`; фильтр по лейблу `instance` после подстановки `{hostname}:{node-exporter-port}`. Для метрик с политикой **`min`** в каталоге в шаблоне указано **`per_timestamp_reduce": "min"`**.

### VM_CPU_CORES

```json
{
  "query": "sum by (instance) (rate(node_cpu_seconds_total{instance=\"{hostname}:{node-exporter-port}\",mode!=\"idle\"}[5m]))",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "instance": "{hostname}:{node-exporter-port}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

### VM_LOAD5

```json
{
  "query": "node_load5{instance=\"{hostname}:{node-exporter-port}\"}",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "instance": "{hostname}:{node-exporter-port}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

### VM_CPU_STEAL

```json
{
  "query": "sum by (instance) (rate(node_cpu_seconds_total{instance=\"{hostname}:{node-exporter-port}\",mode=\"steal\"}[5m]))",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "instance": "{hostname}:{node-exporter-port}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

### VM_MEM_TOTAL

```json
{
  "query": "node_memory_MemTotal_bytes{instance=\"{hostname}:{node-exporter-port}\"}",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "instance": "{hostname}:{node-exporter-port}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

### VM_MEM_AVAIL

```json
{
  "query": "node_memory_MemAvailable_bytes{instance=\"{hostname}:{node-exporter-port}\"}",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "instance": "{hostname}:{node-exporter-port}" }
    },
    "per_timestamp_reduce": "min"
  }
}
```

### VM_SWAP_OUT

```json
{
  "query": "rate(node_vmstat_pswpout{instance=\"{hostname}:{node-exporter-port}\"}[5m])",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "instance": "{hostname}:{node-exporter-port}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

### VM_FS_AVAIL

```json
{
  "query": "node_filesystem_avail_bytes{instance=\"{hostname}:{node-exporter-port}\",mountpoint=\"/\",fstype!~\"tmpfs|overlay\"}",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "instance": "{hostname}:{node-exporter-port}" }
    },
    "per_timestamp_reduce": "min"
  }
}
```

### VM_FS_INODES

```json
{
  "query": "node_filesystem_files_free{instance=\"{hostname}:{node-exporter-port}\",mountpoint=\"/\"}",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "instance": "{hostname}:{node-exporter-port}" }
    },
    "per_timestamp_reduce": "min"
  }
}
```

### VM_DISK_BUSY

```json
{
  "query": "sum by (instance) (rate(node_disk_io_time_seconds_total{instance=\"{hostname}:{node-exporter-port}\"}[5m]))",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "instance": "{hostname}:{node-exporter-port}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

### VM_SWAP_IN

```json
{
  "query": "rate(node_vmstat_pswpin{instance=\"{hostname}:{node-exporter-port}\"}[5m])",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "instance": "{hostname}:{node-exporter-port}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

### VM_FS_SIZE

```json
{
  "query": "node_filesystem_size_bytes{instance=\"{hostname}:{node-exporter-port}\",mountpoint=\"/\",fstype!~\"tmpfs|overlay\"}",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "instance": "{hostname}:{node-exporter-port}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

### VM_DISK_READ_LAT

```json
{
  "query": "sum by (instance) (rate(node_disk_read_time_seconds_total{instance=\"{hostname}:{node-exporter-port}\"}[5m])) / clamp_min(sum by (instance) (rate(node_disk_reads_completed_total{instance=\"{hostname}:{node-exporter-port}\"}[5m])), 0.001)",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "instance": "{hostname}:{node-exporter-port}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

### VM_DISK_WRITE_LAT

```json
{
  "query": "sum by (instance) (rate(node_disk_write_time_seconds_total{instance=\"{hostname}:{node-exporter-port}\"}[5m])) / clamp_min(sum by (instance) (rate(node_disk_writes_completed_total{instance=\"{hostname}:{node-exporter-port}\"}[5m])), 0.001)",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "instance": "{hostname}:{node-exporter-port}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

### VM_NET_ERR_DROP

```json
{
  "query": "sum by (instance) (rate(node_network_receive_drop_total{instance=\"{hostname}:{node-exporter-port}\",device!~\"lo\"}[5m]) + rate(node_network_transmit_drop_total{instance=\"{hostname}:{node-exporter-port}\",device!~\"lo\"}[5m]) + rate(node_network_receive_errs_total{instance=\"{hostname}:{node-exporter-port}\",device!~\"lo\"}[5m]) + rate(node_network_transmit_errs_total{instance=\"{hostname}:{node-exporter-port}\",device!~\"lo\"}[5m]))",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "instance": "{hostname}:{node-exporter-port}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

---

## Семейство `okd` (namespace, пустые лейблы у `sum`)

Запрос уже ограничен `namespace="{namespace}"`. В ответе одна серия с **`metric: {}`**. Используйте **`series.mode": "all"`** (не `label_match` по `namespace` — в ряду нет лейбла `namespace`).

### NS_QUOTA_CPU_USED

```json
{
  "query": "sum(kube_resourcequota{namespace=\"{namespace}\",type=\"used\",resource=\"limits.cpu\"})",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": { "mode": "all" },
    "per_timestamp_reduce": "max"
  }
}
```

### NS_QUOTA_CPU_HARD

```json
{
  "query": "sum(kube_resourcequota{namespace=\"{namespace}\",type=\"hard\",resource=\"limits.cpu\"})",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": { "mode": "all" },
    "per_timestamp_reduce": "max"
  }
}
```

### NS_QUOTA_MEM_USED

```json
{
  "query": "sum(kube_resourcequota{namespace=\"{namespace}\",type=\"used\",resource=\"limits.memory\"})",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": { "mode": "all" },
    "per_timestamp_reduce": "max"
  }
}
```

### NS_QUOTA_MEM_HARD

```json
{
  "query": "sum(kube_resourcequota{namespace=\"{namespace}\",type=\"hard\",resource=\"limits.memory\"})",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": { "mode": "all" },
    "per_timestamp_reduce": "max"
  }
}
```

### NS_QUOTA_STOR_USED

```json
{
  "query": "sum(kube_resourcequota{namespace=\"{namespace}\",type=\"used\",resource=\"requests.storage\"})",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": { "mode": "all" },
    "per_timestamp_reduce": "max"
  }
}
```

### NS_QUOTA_STOR_HARD

```json
{
  "query": "sum(kube_resourcequota{namespace=\"{namespace}\",type=\"hard\",resource=\"requests.storage\"})",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": { "mode": "all" },
    "per_timestamp_reduce": "max"
  }
}
```

---

## Семейство `okd_container`

`sum by (namespace,pod,container)` даёт лейблы **`namespace`**, **`pod`**, **`container`**. Фильтр: **`namespace` + `container`** (реплики разных подов сходятся в **`per_timestamp_reduce`** по политике каталога / шаблона).

### CPU_USAGE

```json
{
  "query": "sum by (namespace,pod,container) (rate(container_cpu_usage_seconds_total{namespace=\"{namespace}\",container!=\"\",container=\"{container}\"}[5m]))",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": {
        "namespace": "{namespace}",
        "container": "{container}"
      }
    },
    "per_timestamp_reduce": "max"
  }
}
```

### CPU_THROTTLE

```json
{
  "query": "sum by (namespace,pod,container) (rate(container_cpu_cfs_throttled_seconds_total{namespace=\"{namespace}\",container!=\"\",container=\"{container}\"}[5m]))",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "namespace": "{namespace}", "container": "{container}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

---

## Спец. метрика discovery контейнеров (infra_type=`okd`)

### FIND_CONTAINERS

Метрика нужна только чтобы **найти список контейнеров в namespace** по ответу Prometheus (по pod’ам) и обновить связи:

- **`metrics` не пишется** (discovery-only)
- `okd_pod.replic_count` = количество рядов с одинаковым лейблом `container`
- если контейнера нет — создаётся запись в `container` и связь в `okd_pod` по `namespace→okd_id`
- после добавления контейнера создаются строки `container_collect_config` для всех метрик `infra_type='okd_container'`

```json
{
  "query": "sum by (namespace,pod,container) (rate(container_cpu_usage_seconds_total{namespace=\"{namespace}\",container!=\"\"}[5m]))",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": { "mode": "all" },
    "per_timestamp_reduce": "max"
  }
}
```

### RAM_USAGE

```json
{
  "query": "sum by (namespace,pod,container) (container_memory_working_set_bytes{namespace=\"{namespace}\",container!=\"\",container=\"{container}\"})",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "namespace": "{namespace}", "container": "{container}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

### RESTARTS (рекомендуемый запрос с `container`; в каталоге Flyway `V6__seed_metric_catalog.sql` — см. SPEC)

```json
{
  "query": "sum by (namespace,pod,container) (increase(kube_pod_container_status_restarts_total{namespace=\"{namespace}\",container=\"{container}\"}[1d]))",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "namespace": "{namespace}", "container": "{container}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

### CPU_REQUESTS

```json
{
  "query": "sum by (namespace,pod,container) (kube_pod_container_resource_requests{namespace=\"{namespace}\",container=\"{container}\",resource=\"cpu\"})",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "namespace": "{namespace}", "container": "{container}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

### RAM_REQUESTS

```json
{
  "query": "sum by (namespace,pod,container) (kube_pod_container_resource_requests{namespace=\"{namespace}\",container=\"{container}\",resource=\"memory\"})",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "namespace": "{namespace}", "container": "{container}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

### CPU_LIMITS

```json
{
  "query": "sum by (namespace,pod,container) (kube_pod_container_resource_limits{namespace=\"{namespace}\",container=\"{container}\",resource=\"cpu\"})",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "namespace": "{namespace}", "container": "{container}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

### RAM_LIMITS

```json
{
  "query": "sum by (namespace,pod,container) (kube_pod_container_resource_limits{namespace=\"{namespace}\",container=\"{container}\",resource=\"memory\"})",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "namespace": "{namespace}", "container": "{container}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

### FS_USAGE

```json
{
  "query": "sum by (namespace,pod,container) (container_fs_usage_bytes{namespace=\"{namespace}\",container!=\"\",container=\"{container}\"})",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "namespace": "{namespace}", "container": "{container}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

### FS_LIMIT

```json
{
  "query": "sum by (namespace,pod,container) (container_fs_limit_bytes{namespace=\"{namespace}\",container!=\"\",container=\"{container}\"})",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": {
      "mode": "label_match",
      "label_match": { "namespace": "{namespace}", "container": "{container}" }
    },
    "per_timestamp_reduce": "max"
  }
}
```

---

## Семейство `docker`

Для Docker-контейнеров метрики “выделенных ресурсов” обычно берутся из cAdvisor (семейство `container_spec_*`).

Примечания для новичков:

- если у контейнера **нет лимита**, некоторые `container_spec_*` могут отсутствовать или быть 0 — это нормально
- лейблы у cAdvisor зависят от конфигурации, но в проекте плейсхолдер — это `{container}` (как и для `okd_container`)

### CPU_LIMITS (Docker)

```json
{
  "query": "max by (container) (container_spec_cpu_quota{container=\"{container}\"} / clamp_min(container_spec_cpu_period{container=\"{container}\"}, 1))",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": { "mode": "label_match", "label_match": { "container": "{container}" } },
    "per_timestamp_reduce": "last"
  }
}
```

### RAM_LIMITS (Docker)

```json
{
  "query": "max by (container) (container_spec_memory_limit_bytes{container=\"{container}\"})",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": { "mode": "label_match", "label_match": { "container": "{container}" } },
    "per_timestamp_reduce": "last"
  }
}
```

### FS_LIMIT (Docker)

```json
{
  "query": "max by (container) (container_fs_limit_bytes{container=\"{container}\"})",
  "response_parse": {
    "format": "prometheus_api_v1",
    "result_kind": "matrix",
    "series": { "mode": "label_match", "label_match": { "container": "{container}" } },
    "per_timestamp_reduce": "last"
  }
}
```

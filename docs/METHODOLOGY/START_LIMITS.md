Продолжаю. Ниже — **практическое продолжение к `METHODOLOGY/METHODOLOGY.v2.md`**: набор **стартовых порогов**, **правила округления рекомендаций** и **шаблон реализации** для Prometheus / VictoriaMetrics. Это логично дополняет уже существующие разделы 7–8, где у тебя описаны реестр метрик, формат условий и сами рекомендации для VM / OKD namespace / OKD service  

# Приложение A. Стартовые пороги по умолчанию

Эти значения не являются «истиной для всех», а служат **отправной точкой для калибровки**, как и указано в методологии: пороги всегда привязываются к реальному профилю нагрузки и SLO 

## A.1. CPU

| Параметр | Значение по умолчанию | Смысл |
| --- | --- | --- |
| `<T_cpu_target_ratio>` | `0.70` | после изменения пик CPU должен занимать около 70% ресурса |
| `<T_cpu_high>` | `0.85` | VM / service близки к потолку |
| `<T_cpu_low>` | `0.45` | CPU заметно завышен |
| `<T_load_high>` | `1.20` | нормализованный `load / vCPU` уже высок |
| `<T_load_low>` | `0.70` | очередь на CPU стабильно низкая |
| `<T_throttle_rate>` | `0.05` | заметный постоянный throttling |
| `<T_throttle_s_per_day>` | `300` | более 5 минут throttling в сутки — уже повод разбирать |

## A.2. RAM

| Параметр | Значение по умолчанию | Смысл |
| --- | --- | --- |
| `<T_mem_target_ratio>` | `0.75` | после изменения пик памяти занимает около 75% |
| `<T_mem_low>` | `0.50` | ресурс памяти заметно завышен |
| `<T_near_mem_limit>` | `0.85` | working set уже близко к limit |
| `<T_mem_avail_bytes>` | зависит от размера VM | нижний безопасный запас RAM |
| `<T_swap_rate>` | `> 0` устойчиво | для RAM это уже симптом давления |
| шаг уменьшения RAM | `10–15%` | память режем осторожнее CPU |

### Рекомендованный `<T_mem_avail_bytes>` для VM

| Размер RAM VM | Минимальный запас `MemAvailable` |
| --- | --- |
| до `8 GiB` | `1 GiB` |
| `8–32 GiB` | `2 GiB` |
| `32–128 GiB` | `4 GiB` |
| больше `128 GiB` | `8 GiB` |

## A.3. Диск / storage

| Параметр | Значение по умолчанию | Смысл |
| --- | --- | --- |
| `<T_disk_target_ratio>` | `0.70` | целевая заполненность после изменения |
| `<T_disk_low>` | `0.20` | осталось менее 20% — риск |
| `<T_disk_low_for_down>` | `0.50` | если пик ниже 50%, можно думать о снижении |
| `<T_quota_high>` | `0.85` | namespace quota близка к потолку |
| `<T_quota_low>` | `0.50` | квота заметно завышена |
| `<T_quota_storage_low>` | `0.40` | storage quota долго недоиспользуется |
| `<T_forecast_horizon>` | `90d` | горизонт прогноза для роста диска |

## A.4. Ephemeral storage для контейнеров

| Параметр | Значение по умолчанию |
| --- | --- |
| `<T_fs_ratio>` | `0.85` |
| `<T_fs_low>` | `0.50` |

---

# Приложение B. Правила округления рекомендаций

В самой методологии уже есть идея менять ресурсы **не резко**, а небольшими шагами, особенно при уменьшении  Поэтому полезно формализовать округление.

## B.1. VM CPU

* увеличение:
  * минимум `+1 vCPU`
  * максимум `+2 vCPU` за одну итерацию без ручного подтверждения
* уменьшение:
  * минимум `-1 vCPU`, если расчёт это допускает
  * максимум `25%` за шаг

## B.2. VM RAM

Округление вверх / вниз делать до стандартного каталога платформы, например:

* `+/- 1 GiB` для маленьких VM
* `+/- 2 GiB`
* `+/- 4 GiB`
* `+/- 8 GiB`

Правило:

* увеличение — округлять **вверх**
* уменьшение — округлять **вниз только в пределах safe-step**

## B.3. VM Disk

Округление до платформенного шага:

* `20 GiB`
* `50 GiB`
* `100 GiB`

Для уменьшения диска на VM рекомендация остаётся **только на следующий цикл / миграцию**, что соответствует логике методологии по дискам и storage lifecycle 

## B.4. OKD CPU / memory limits

Рекомендованные шаги:

* CPU:
  * округлять до `100m` или `250m`
* memory:
  * округлять до `128Mi`, `256Mi`, `512Mi`, `1Gi`

## B.5. Namespace quota

* CPU quota — округлять до `1 core`
* memory quota — до `1 GiB`
* storage quota — до `10 GiB`, `20 GiB` или `50 GiB`

---

# Приложение C. Confidence score для рекомендаций

В раздел 8.5 у тебя уже заложен формат результата с полем `Confidence`  Ниже — простой способ его заполнять.

## `high`

Ставим, если одновременно:

* данные полные
* окно 30 дней полное
* нет missing series
* нет конфликтующих симптомов
* SLO стабилен
* change history понятен

## `medium`

Ставим, если:

* данные в целом нормальные
* есть 1–2 фактора неопределённости:
  * недавний релиз
  * неполный 30d горизонт
  * подозрение на HPA-искажение
  * частично отсутствуют ancillary-метрики

## `low`

Ставим, если:

* высокий `steal`
* есть network drops/errors
* есть disk latency issue
* неполные метрики
* тренд может быть искажён сменой конфигурации

---

# Приложение D. Шаблон `recording rules`

Ниже — не полный production-манифест, а **каркас**, чтобы не пересчитывать длинные выражения в каждом алерте / отчёте.

```yaml
groups:
  - name: rightsizing-vm-recording
    interval: 5m
    rules:
      - record: vm:cpu_usage_cores:rate5m
        expr: sum by (instance) (rate(node_cpu_seconds_total{mode!~"idle|iowait|steal"}[5m]))

      - record: vm:cpu_steal_cores:rate5m
        expr: sum by (instance) (rate(node_cpu_seconds_total{mode="steal"}[5m]))

      - record: vm:mem_used_bytes
        expr: node_memory_MemTotal_bytes - node_memory_MemAvailable_bytes

      - record: vm:fs_used_bytes
        expr: node_filesystem_size_bytes{fstype!=""} - node_filesystem_avail_bytes{fstype!=""}

      - record: vm:load_per_vcpu
        expr: node_load5 / on(instance) group_left vcpu_count
```

Для `vcpu_count` лучше иметь отдельную нормализованную series.
Практичный вариант, который почти всегда есть вместе с node-exporter: посчитать количество CPU по лейблу `cpu` в `node_cpu_seconds_total`.
Пример (универсально и правильно “по каждой VM отдельно”):
`count by (instance) (count by (instance, cpu) (node_cpu_seconds_total{instance="<vm>"}))`.

---

# Приложение E. Шаблон `alerting / recommendation rules`

Это уже не pager-alerts, а именно **технические правила для генерации кандидатов на изменение**, что соответствует разделу 8: рекомендации, а не аварии 

## E.1. VM CPU up

```yaml
- alert: VmCpuRightsizeUpCandidate
  expr: |
    (
      max_over_time(vm:cpu_usage_cores:rate5m[30d]) / vcpu_count
    ) > 0.85
  for: 1h
  labels:
    severity: info
    class: recommendation
    rule_id: R-VM-CPU-UP-01
  annotations:
    summary: "VM CPU increase candidate"
    description: "Peak CPU is near current vCPU capacity"
```

## E.2. VM RAM down

```yaml
- alert: VmRamRightsizeDownCandidate
  expr: |
    (
      max_over_time(vm:mem_used_bytes[30d]) / vm_ram_bytes
    ) < 0.50
    and
    max_over_time(rate(node_vmstat_pswpout[5m])[30d:5m]) == 0
  for: 6h
  labels:
    severity: info
    class: recommendation
    rule_id: R-VM-RAM-DOWN-01
  annotations:
    summary: "VM RAM decrease candidate"
    description: "Memory peak is low and no swap is observed"
```

## E.3. Namespace quota up

```yaml
- alert: NamespaceCpuQuotaIncreaseCandidate
  expr: |
    max_over_time(
      (
        kube_resourcequota{type="used",resource="limits.cpu"}
        /
        kube_resourcequota{type="hard",resource="limits.cpu"}
      )[30d]
    ) > 0.85
  for: 6h
  labels:
    severity: info
    class: recommendation
    rule_id: R-NS-CPU-UP-01
```

## E.4. Service RAM up

```yaml
- alert: ServiceMemoryLimitIncreaseCandidate
  expr: |
    max_over_time(
      (
        sum by (namespace) (container_memory_working_set_bytes{container!="",image!=""})
        /
        clamp_min(sum by (namespace) (kube_pod_container_resource_limits{resource="memory"}), 1)
      )[30d:5m]
    ) > 0.85
  for: 1h
  labels:
    severity: info
    class: recommendation
    rule_id: R-SVC-RAM-UP-01
```

---

# Приложение F. Шаблон расчёта итоговой рекомендации

Лучше не пытаться весь текст рекомендации собрать прямо в PromQL. Практичнее сделать так:

1. `recording rules` считают пики и derived ratios
2. отдельный job / exporter / script забирает значения
3. он уже вычисляет:
   * `current`
   * `peak`
   * `target`
   * `delta`
   * `confidence`
   * `blocked_by`

## F.1. Формулы

### CPU

```text
target_cpu = ceil(cpu_peak_30d / T_cpu_target_ratio)
delta_cpu = target_cpu - current_cpu
```

### RAM

```text
target_ram = ceil(mem_peak_30d / T_mem_target_ratio)
delta_ram = target_ram - current_ram
```

### Disk

```text
target_disk = ceil(max(disk_peak_30d, disk_forecast_horizon) / T_disk_target_ratio)
delta_disk = target_disk - current_disk
```

### Namespace quota

```text
target_quota_cpu = ceil(used_cpu_peak_30d / T_cpu_target_ratio)
delta_quota_cpu = target_quota_cpu - current_quota_cpu
```

### OKD service limit

```text
target_limit_mem = ceil(mem_workingset_peak_30d / T_mem_target_ratio)
delta_limit_mem = target_limit_mem - current_limit_mem
```

---

# Приложение G. Что ещё стоит добавить в репозиторий рядом с `METHODOLOGY/METHODOLOGY.v2.md`

Чтобы документ работал как operational standard, я бы рядом с ним добавил ещё 3 файла:

## `THRESHOLDS.md`

Там хранить:

* значения `<T_...>`
* сервисные исключения
* tiering:
  * tier-1
  * tier-2
  * batch
  * dev

## `RUNBOOK-RIGHTSIZING.md`

Там хранить процедуру:

1. проверить сигнал
2. проверить SLO
3. проверить релизы / HPA / quota / storage
4. применить change
5. наблюдать 24–72 часа
6. откатить при критериях X

## `PROMETHEUS_RULES.yaml`

Там хранить:

* `recording rules`
* `recommendation alerts`
* нормализованные label conventions

---

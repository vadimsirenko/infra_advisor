# Методология сбора и анализа метрик инфраструктуры

Документ описывает **методику** сбора, хранения и интерпретации метрик в духе **наблюдаемости и SRE**. Речь не про «сделать побольше дашбордов», а про то, чтобы по метрикам уверенно отвечать на рабочие вопросы эксплуатации: **что происходит сейчас**, **какой есть запас до ограничений**, **растёт ли потребление**, **есть ли деградация**, и **когда можно безопасно менять сайзинг**.

Для этого используем измеримые сигналы, **устойчивые окна и агрегаты**: смотрим не на одиночный всплеск, а на картину за период; чётко разделяем **аварии**, **ранние предупреждения** и **плановые рекомендации**; а там, где вопрос звучит как «хватает ли ресурсов сервису», опираемся на **SLO** — задержки, ошибки, доступность, — а не только на «занято 40% CPU».

Цель документа — помочь оценивать **достаточность ресурсов** и принимать решения по **capacity planning** и **rightsizing** для:

* **виртуальных машин Linux**
* **Kubernetes / OKD**
  * кластер
  * namespace
  * workloads / pod / containers

Документ не привязан к конкретному стенду или версии Prometheus: здесь описаны **принципы и логика**, которые можно перенести в вашу среду. Пороги всегда нужно **калибровать** под вашу нагрузку и договорённости по SLO — то есть под то, как именно устроены пики и что считается «нормально» по задержкам и ошибкам.

## Оглавление

1. Принципы наблюдаемости ресурсов
   * 1.1. Какие вопросы должна отвечать система метрик
   * 1.2. Золотые сигналы для ресурсов

2. Как собирать и хранить метрики
   * 2.1. Источники метрик
   * 2.2. Временная корректность и полнота
   * 2.3. Горизонты хранения и агрегации

3. Методика анализа и применения правил
   * 3.1. Правила ≠ рекомендации: разделяйте классы
   * 3.2. Окна, устойчивость и базовые агрегаты
   * 3.3. Принцип «конфиг меняется»
   * 3.4. Безопасный процесс применения рекомендаций

4. Методика для Linux VM и узлов
   * 4.1. Минимальный набор измерений
   * 4.2. Классы сигналов и пороги
   * 4.3. Интерпретация и типовые ошибки

5. Методика для Kubernetes / OKD
   * 5.1. Уровни наблюдаемости и минимальный набор измерений
   * 5.2. Правила мониторинга: уровень агрегации и смысл метрик
   * 5.3. Квоты и согласованность декларативной модели
   * 5.4. Rightsizing: критерии до изменения конфигурации

6. Итог: минимальная матрица сигналов → действий

7. Реестр метрик
   * 7.0. Как читать таблицы ниже
   * 7.0.1. Как получить «дата → значение» за 90 дней
   * 7.1. Реестр: VM / Linux узлы
   * 7.2. Реестр: OKD namespace
   * 7.3. Реестр: OKD service / containers

8. Правила формирования рекомендаций
   * 8.1. Общие положения
   * 8.2. Навигация: CPU / RAM / диск
   * 8.3. Таблица: условие → рекомендация → обоснование
   * 8.4. Правила-блокировки и уточнения
   * 8.5. Формат итоговой рекомендации

---

## 1. Принципы наблюдаемости ресурсов

Перед тем как выбирать метрики и писать запросы, полезно понять, **зачем** мы их собираем. Ниже — «контракт» между инфраструктурой и теми, кто пользуется метриками: если на вопрос из таблицы нельзя ответить данными, значит, в телеметрии или в сроках хранения есть пробел.

### 1.1. Какие вопросы должна отвечать система метрик

| **Цель** | **Вопрос** |
| --- | --- |
| **Использование** | Что происходит сейчас и в пиках? |
| **Запас (headroom)** | Сколько осталось до лимитов, квот и ёмкости? |
| **Тренд** | Растёт ли потребление и с какой скоростью? |
| **Стабильность** | Это разовый всплеск или устойчивое поведение? |
| **Деградация** | Есть ли уже симптом нехватки ресурса? |
| **Решение** | Нужно увеличивать, уменьшать или не трогать? |

### 1.2. Золотые сигналы для ресурсов

Для ресурсов удобна простая модель из трёх групп сигналов:

* **Usage** — сколько реально потребляем
* **Saturation** — насколько близки к потолку или очереди
* **Symptoms** — признаки, что ресурса уже не хватает

Практически это означает:

* по **CPU** мало смотреть только на usage; важны также `load`, `run queue`, `throttling`, `steal`
* по **памяти** мало смотреть на «занято %»; важны `MemAvailable`, `working_set`, `swap`, `OOM`
* по **диску** мало смотреть только на `used %`; важны `growth`, `latency`, `queue`, `inodes`
* по **сети** важно не только `rx/tx`, но и `drops/errors`

---

## 2. Как собирать и хранить метрики

Сбор и хранение — основа. Если метрики **неполные**, **сбиты по времени** или **хранятся слишком мало**, анализ capacity превращается в гадание.

### 2.1. Источники метрик

Мы собираем метрики из разных источников, потому что они отвечают на разные вопросы.

На **узле / VM** измеряем:

* CPU
* RAM
* disk
* network

Это делаем через:

* `node_exporter`
* OS / storage exporters
* при необходимости — RAID / CSI / NVMe / SMART exporters

В **OKD** нужны два вида данных:

1. **Что заявлено в конфигурации**
   * `requests`
   * `limits`
   * `ResourceQuota`
   * статусы объектов

2. **Что реально потребляют контейнеры**
   * фактический CPU
   * фактическая память
   * фактический ephemeral storage
   * throttling
   * restarts

Источники:

* `kube-state-metrics`
* `cAdvisor` / `CRI`-метрики контейнеров
* метрики control plane отдельно от ресурсных

### 2.2. Временная корректность и полнота

Метрики полезны только тогда, когда им можно доверять:

* время на узлах, экспортёрах и сервере метрик синхронизировано
* scrape не пропускается регулярно
* retention достаточен для анализа
* downsampling не «съедает» пики

Если источник недоступен или данные неполные:

* рекомендации на этом уровне считаются недостоверными
* сначала чиним telemetry pipeline
* потом принимаем решение по ресурсам

Мы отдельно следим за тем, что сбор вообще работает:

* метрика `up` для таргетов
* доля успешных scrape и частота ошибок
* длительность scrape
* лаг записи / доставки в хранилище

Важно различать:

* **истинный ноль**
* **нет данных**

Если это не различать, легко принять решение на основе «пустого места» на графике.

### 2.3. Горизонты хранения и агрегации

Минимально полезные горизонты:

* **операционная диагностика** — минуты / часы
* **ранние предупреждения** — 1–7 дней
* **rightsizing** — 14–30 дней
* **диск и ёмкость** — 30–90 дней

Базовые окна:

* `rate(...[5m])` — «живое» значение
* `avg_over_time(...[30m])` — сгладить шум
* `max_over_time(...[7d|14d|30d])` — поймать пик
* `min_over_time(...[7d|30d])` — поймать худший запас
* `predict_linear(...[30d], horizon)` — прогноз по диску и квотам

---

## 3. Методика анализа и применения правил

### 3.1. Правила ≠ рекомендации: разделяйте классы

Важно различать три класса сигналов:

* **авария**
  * проблема уже бьёт по стабильности или вот-вот ударит
* **риск**
  * мы устойчиво идём к потолку
* **рекомендация**
  * это кандидат на изменение конфигурации, а не pager

Раздел 8 этого документа описывает именно **рекомендации**, а не аварийные алерты.

### 3.2. Окна, устойчивость и базовые агрегаты

Не делаем вывод по одному всплеску. Используем:

* короткое окно — для оперативного понимания
* длинное окно — для решения о сайзинге
* устойчивость — условие должно держаться разумное время

Практически:

* для CPU / memory rightsizing смотрим пики **14–30 дней**
* для диска смотрим пики и тренд **30–90 дней**
* для уменьшения ресурса нужно больше подтверждений, чем для увеличения

### 3.3. Принцип «конфиг меняется»

Это одна из самых частых ошибок.

Нельзя интерпретировать тренд, не учитывая:

* релизы приложения
* изменение `requests/limits`
* изменение числа реплик
* HPA / VPA
* переезд на другую VM / другой storage
* включение фоновых задач, бэкапов, отчётов

Иначе можно принять изменение конфигурации за рост нагрузки или наоборот.

### 3.4. Безопасный процесс применения рекомендаций

Любая рекомендация на изменение ресурсов применяется по схеме:

1. **подтвердить сигнал**
2. **проверить SLO и соседние метрики**
3. **изменить малым шагом**
4. **наблюдать**
5. **иметь rollback criteria**

Правила для уменьшения ресурса:

* уменьшать только при стабильном SLO
* для CPU — обычно не больше `25%` за шаг
* для RAM — чаще `10–15%` за шаг
* для диска на VM — как правило, только на следующий цикл / миграцию

---

## 4. Методика для Linux VM и узлов

### 4.1. Минимальный набор измерений

Для Linux VM / узлов минимальный набор измерений включает:

* **CPU**
  * usage в ядрах
  * `load1/5/15` или run queue
  * `steal`
* **memory**
  * `MemTotal`
  * `MemAvailable`
  * paging / swap indicators
* **disk**
  * size
  * avail
  * inodes
  * IO busy
  * read/write latency
* **network**
  * rx / tx
  * drops / errors

### 4.2. Классы сигналов и пороги

#### CPU

Смотрим три типа сигналов:

* **usage**
  * сколько ядер реально занято
* **saturation**
  * `load / vCPU`
  * run queue
* **symptoms**
  * `steal`
  * деградация latency / SLO

Отправная точка для калибровки:

* `cpu_peak / vcpu > 0.85` — близко к потолку
* `cpu_peak / vcpu < 0.45` — кандидат на уменьшение
* `load_per_vcpu > 1.2` устойчиво — риск saturation
* `steal > 0` устойчиво — проверить гипервизор

#### Память

Смотрим:

* `MemAvailable`
* `MemTotal - MemAvailable`
* `pswpin/pswpout`

Отправная точка:

* низкий `MemAvailable` — риск
* sustained `pswpout` — уже симптом нехватки
* высокий запас `MemAvailable` долго и без swap — кандидат на уменьшение

#### Диск

Смотрим:

* `avail`
* `size - avail`
* скорость заполнения
* прогноз
* inodes
* latency

Отправная точка:

* `avail/size < 0.20` — риск
* прогноз заполнения < 90 дней — рекомендация на увеличение
* `peak_used/size < 0.50` долго и тренд плоский — кандидат на уменьшение на следующий цикл

#### Сеть

Смотрим:

* throughput
* drops
* errors

Если есть drops/errors, рекомендации по CPU/RAM даём осторожнее.

### 4.3. Интерпретация и типовые ошибки

* Высокий **CPU%** сам по себе не всегда проблема.
  Для batch-нагрузки это может быть нормально, если:
  * нет бесконечной очереди
  * SLO не деградирует

* По памяти частая ошибка — смотреть только на «занято 90%».
  В Linux важнее:
  * `MemAvailable`
  * `swap`
  * OOM / symptoms

* По диску частая ошибка — смотреть только на `used %`.
  На практике критичны:
  * скорость заполнения
  * latency
  * queue
  * inode exhaustion

* Низкий CPU usage не всегда означает, что CPU можно уменьшить:
  процесс мог стоять в ожидании диска или сети.

---

## 5. Методика для Kubernetes / OKD

В OKD ресурсы задаются **декларативно**. Поэтому всегда различаем три вещи:

1. **что заявлено**
   * requests
   * limits
   * quotas

2. **что реально потребляется**
   * фактический CPU / memory / storage контейнеров

3. **что происходит при ограничениях**
   * throttling
   * OOM
   * restarts
   * pending / unschedulable

### 5.1. Уровни наблюдаемости и минимальный набор измерений

#### Уровень контейнера / pod

* CPU usage
* CPU throttling
* memory working set
* restarts / OOM
* ephemeral storage usage

#### Уровень workload

* requests / limits
* реплики
* HPA / VPA
* latency / queues приложения

#### Уровень namespace

* quotas
* quota utilization

#### Уровень кластера

* allocatable vs requested / limited
* pending / unschedulable
* node pressure

### 5.2. Правила мониторинга: уровень агрегации и смысл метрик

* В одном правиле не смешиваем pod, namespace и cluster.
* Сначала приводим в порядок `requests/limits`, потом оптимизируем.
* Для **CPU** важнее **throttling** и latency, чем «процент от лимита».
* Для **memory** важнее **working_set**, OOM и restarts.
* Для rightsizing requests важна связка:
  * `usage / request`
  * качество размещения
  * отсутствие деградации на пиках

### 5.3. Квоты и согласованность декларативной модели

Квоты ограничивают не фактическое потребление, а то, что Kubernetes считает занятым по правилам квоты.

Поэтому следим за согласованностью:

* сумма `requests` или `limits` в namespace не превышает quota
* policy не противоречит тому, как мы реально планируем ёмкость
* если quota близка к потолку, это не всегда значит «ресурсов реально мало» — возможно, завышены requests / limits

### 5.4. Rightsizing: критерии до изменения конфигурации

Перед изменением помним:

* **Requests**
  * гарантированный минимум
  * влияют на планирование и упаковку на нодах

* **Limits**
  * потолок
  * для CPU → throttling
  * для memory → OOM

Кандидат на **уменьшение** проходит все проверки одновременно:

* низкие пики usage за 14–30 дней
* отсутствие throttling / OOM / restarts
* отсутствие деградации SLO на пиках
* нет влияния HPA / burst-поведения, которое искажает картину

Если хотя бы одно условие не выполняется, уменьшение либо не делаем, либо делаем только после разбора причин и с очень маленьким шагом.

---

## 6. Итог: минимальная матрица сигналов → действий

| **Сигнал** | **Класс** | **Действие** |
| --- | --- | --- |
| OOM / restarts рост | авария | быстро вернуть стабильность, затем разбор причины |
| CPU throttling устойчиво + рост latency | авария / риск | проверить limits, реплики, burst-нагрузку |
| Swap / paging на VM устойчиво | риск / авария | увеличить RAM или устранить утечку / всплеск |
| Disk latency / queue высокий | риск / авария | разбор IO bottleneck, не уменьшать CPU/RAM |
| Диск близко к заполнению или прогноз быстрого исчерпания | риск | расширить ёмкость или очистить данные |
| Quota близка к потолку | риск | увеличить quota или уменьшить завышенные requests/limits |
| Низкие пики usage долго, без симптомов и при стабильном SLO | рекомендация | кандидат на экономию через rightsizing |

---

## 7. Реестр метрик

Этот раздел — шпаргалка по метрикам. Здесь собраны метрики, которые используются для:

* понимания текущего состояния
* оценки запасов и рисков
* подготовки данных для capacity planning и rightsizing

### 7.0. Как читать таблицы ниже

В каждой строке:

* **Название метрики** — имя серии
* **Простыми словами** — человеческий смысл
* **К чему относится** — VM / namespace / service
* **Базовый расчёт** — формула для живого графика
* **Суточный ряд на 90 дней** — формула для тренда
* **Типичные числа** — ориентир
* **Где используется** — ссылка на логику документа

Подстановки:

* `<vm>` — конкретная VM / узел
* `<ns>` — namespace в OKD
* `<mp>` — точка монтирования
* `<dev>` — устройство диска
* `<vcpu_current>` — текущее число vCPU
* `<ram_current>` — текущий размер RAM
* `<disk_current>` — текущий размер диска / ФС / лимита

Практическое допущение в InfraAdvisor (текущее состояние реализации):

* для VM метрики диска в рекомендациях и в UI сейчас считаются **только по корневой файловой системе `mountpoint="/"`**
  * то есть “HDD” для VM = “заполненность `/`”
  * если основные данные живут на `/var`, `/data` и т.п. — это нужно учесть и настроить/расширить модель (иначе выводы по диску будут неполные)

### 7.0.1. Как получить «дата → значение» за 90 дней

PromQL не возвращает дату текстом, а возвращает пары `timestamp → value`. Для длинных трендов используем `query_range` с дневным шагом.

Идея простая:

* для «что было худшим за день»:
  * `max_over_time(metric[1d])`
* для «какой был минимум за день»:
  * `min_over_time(metric[1d])`
* для «какое было среднее за день»:
  * `avg_over_time(metric[1d])`

---

### 7.1. Реестр: VM / Linux узлы

| **Название метрики** | **Простыми словами** | **К чему относится** | **Базовый расчёт** | **Суточный ряд на 90 дней** | **Типичные числа** | **Где это используется** |
| --- | --- | --- | --- | --- | --- | --- |
| `node_cpu_seconds_total` | Реальное потребление CPU на VM в ядрах | VM | `sum by (instance) (rate(node_cpu_seconds_total{instance="<vm>",mode!~"idle|iowait|steal"}[5m]))` | `max_over_time((sum by (instance) (rate(node_cpu_seconds_total{instance="<vm>",mode!~"idle|iowait|steal"}[5m])))[1d:5m])` | `>= 0` ядер | 4.1, 8 |
| `node_load5` | Средняя очередь на CPU | VM | `node_load5{instance="<vm>"}` | `max_over_time(node_load5{instance="<vm>"}[1d])` | зависит от `vCPU` | 4.2, 8 |
| derived `load_per_vcpu` | Нормализованный load | VM | `node_load5{instance="<vm>"} / <vcpu_current>` | `max_over_time((node_load5{instance="<vm>"} / <vcpu_current>)[1d])` | около `1` уже повод смотреть | 4.2, 8 |
| `node_cpu_seconds_total{mode="steal"}` | CPU steal time | VM | `sum by (instance) (rate(node_cpu_seconds_total{instance="<vm>",mode="steal"}[5m]))` | `max_over_time((sum by (instance) (rate(node_cpu_seconds_total{instance="<vm>",mode="steal"}[5m])))[1d:5m])` | `>= 0` | 4.2, 8 |
| `node_memory_MemTotal_bytes` | Полный объём RAM | VM | `node_memory_MemTotal_bytes{instance="<vm>"}` | `max_over_time(node_memory_MemTotal_bytes{instance="<vm>"}[1d])` | `> 0` | 4.1, 8 |
| `node_memory_MemAvailable_bytes` | Реально доступная память | VM | `node_memory_MemAvailable_bytes{instance="<vm>"}` | `min_over_time(node_memory_MemAvailable_bytes{instance="<vm>"}[1d])` | `>= 0` | 4.1, 8 |
| derived `mem_used_bytes` | Грубое фактическое использование RAM | VM | `node_memory_MemTotal_bytes{instance="<vm>"} - node_memory_MemAvailable_bytes{instance="<vm>"}` | `max_over_time(((node_memory_MemTotal_bytes{instance="<vm>"} - node_memory_MemAvailable_bytes{instance="<vm>"}))[1d:5m])` | `>= 0` | 8 |
| `node_vmstat_pswpin`, `node_vmstat_pswpout` | Paging / swap | VM | `rate(node_vmstat_pswpout{instance="<vm>"}[5m])` | `max_over_time(rate(node_vmstat_pswpout{instance="<vm>"}[5m])[1d:5m])` | важен рост | 4.2, 8 |
| `node_filesystem_size_bytes` | Полный размер файловой системы | VM | `node_filesystem_size_bytes{instance="<vm>",mountpoint="<mp>",fstype!=""}` | `max_over_time(node_filesystem_size_bytes{instance="<vm>",mountpoint="<mp>",fstype!=""}[1d])` | `> 0` | 4.1, 8 |
| `node_filesystem_avail_bytes` | Доступное место | VM | `node_filesystem_avail_bytes{instance="<vm>",mountpoint="<mp>",fstype!=""}` | `min_over_time(node_filesystem_avail_bytes{instance="<vm>",mountpoint="<mp>",fstype!=""}[1d])` | `>= 0` | 4.1, 8 |
| derived `fs_used_bytes` | Использование ФС | VM | `node_filesystem_size_bytes{instance="<vm>",mountpoint="<mp>",fstype!=""} - node_filesystem_avail_bytes{instance="<vm>",mountpoint="<mp>",fstype!=""}` | `max_over_time(((node_filesystem_size_bytes{instance="<vm>",mountpoint="<mp>",fstype!=""} - node_filesystem_avail_bytes{instance="<vm>",mountpoint="<mp>",fstype!=""}))[1d:5m])` | `>= 0` | 8 |
| `node_filesystem_files`, `node_filesystem_files_free` | Inodes | VM | `node_filesystem_files_free{instance="<vm>",mountpoint="<mp>"} / node_filesystem_files{instance="<vm>",mountpoint="<mp>"}` | `min_over_time((node_filesystem_files_free{instance="<vm>",mountpoint="<mp>"} / node_filesystem_files{instance="<vm>",mountpoint="<mp>"}))[1d]` | `0...1` | 4.1, 8 |
| `node_disk_io_time_seconds_total` | Занятость диска | VM | `rate(node_disk_io_time_seconds_total{instance="<vm>",device="<dev>"}[5m])` | `avg_over_time(rate(node_disk_io_time_seconds_total{instance="<vm>",device="<dev>"}[5m])[1d:5m])` | `0...1` | 4.2, 8 |
| `node_disk_read_time_seconds_total`, `node_disk_reads_completed_total` | Средняя read latency | VM | `rate(node_disk_read_time_seconds_total{instance="<vm>",device="<dev>"}[5m]) / clamp_min(rate(node_disk_reads_completed_total{instance="<vm>",device="<dev>"}[5m]), 0.001)` | `max_over_time(((rate(node_disk_read_time_seconds_total{instance="<vm>",device="<dev>"}[5m]) / clamp_min(rate(node_disk_reads_completed_total{instance="<vm>",device="<dev>"}[5m]), 0.001)))[1d:5m])` | важен рост | 4.2, 8 |
| `node_disk_write_time_seconds_total`, `node_disk_writes_completed_total` | Средняя write latency | VM | `rate(node_disk_write_time_seconds_total{instance="<vm>",device="<dev>"}[5m]) / clamp_min(rate(node_disk_writes_completed_total{instance="<vm>",device="<dev>"}[5m]), 0.001)` | `max_over_time(((rate(node_disk_write_time_seconds_total{instance="<vm>",device="<dev>"}[5m]) / clamp_min(rate(node_disk_writes_completed_total{instance="<vm>",device="<dev>"}[5m]), 0.001)))[1d:5m])` | важен рост | 4.2, 8 |
| `node_network_receive_drop_total`, `node_network_transmit_drop_total`, `node_network_receive_errs_total`, `node_network_transmit_errs_total` | Потери и ошибки сети | VM | `rate(node_network_receive_drop_total{instance="<vm>",device!~"lo"}[5m]) + rate(node_network_transmit_drop_total{instance="<vm>",device!~"lo"}[5m]) + rate(node_network_receive_errs_total{instance="<vm>",device!~"lo"}[5m]) + rate(node_network_transmit_errs_total{instance="<vm>",device!~"lo"}[5m])` | `max_over_time((rate(node_network_receive_drop_total{instance="<vm>",device!~"lo"}[5m]) + rate(node_network_transmit_drop_total{instance="<vm>",device!~"lo"}[5m]) + rate(node_network_receive_errs_total{instance="<vm>",device!~"lo"}[5m]) + rate(node_network_transmit_errs_total{instance="<vm>",device!~"lo"}[5m]))[1d:5m])` | важен рост | 4.2, 8 |

---

### 7.2. Реестр: OKD namespace

| **Название метрики** | **Простыми словами** | **К чему относится** | **Базовый расчёт** | **Суточный ряд на 90 дней** | **Типичные числа** | **Где это используется** |
| --- | --- | --- | --- | --- | --- | --- |
| `kube_resourcequota` hard CPU | Потолок квоты по CPU | OKD namespace | `kube_resourcequota{namespace="<ns>",type="hard",resource="limits.cpu"}` | `max_over_time(kube_resourcequota{namespace="<ns>",type="hard",resource="limits.cpu"}[1d])` | `> 0` | 5.3, 8 |
| `kube_resourcequota` used CPU | Использование CPU-квоты | OKD namespace | `kube_resourcequota{namespace="<ns>",type="used",resource="limits.cpu"}` | `max_over_time(kube_resourcequota{namespace="<ns>",type="used",resource="limits.cpu"}[1d])` | `>= 0` | 5.3, 8 |
| derived `quota_cpu_ratio` | `used / hard` по CPU | OKD namespace | `kube_resourcequota{namespace="<ns>",type="used",resource="limits.cpu"} / kube_resourcequota{namespace="<ns>",type="hard",resource="limits.cpu"}` | `max_over_time((kube_resourcequota{namespace="<ns>",type="used",resource="limits.cpu"} / kube_resourcequota{namespace="<ns>",type="hard",resource="limits.cpu"})[1d])` | `0...1+` | 8 |
| `kube_resourcequota` hard memory | Потолок квоты по memory | OKD namespace | `kube_resourcequota{namespace="<ns>",type="hard",resource="limits.memory"}` | `max_over_time(kube_resourcequota{namespace="<ns>",type="hard",resource="limits.memory"}[1d])` | `> 0` | 5.3, 8 |
| `kube_resourcequota` used memory | Использование memory-квоты | OKD namespace | `kube_resourcequota{namespace="<ns>",type="used",resource="limits.memory"}` | `max_over_time(kube_resourcequota{namespace="<ns>",type="used",resource="limits.memory"}[1d])` | `>= 0` | 5.3, 8 |
| derived `quota_mem_ratio` | `used / hard` по memory | OKD namespace | `kube_resourcequota{namespace="<ns>",type="used",resource="limits.memory"} / kube_resourcequota{namespace="<ns>",type="hard",resource="limits.memory"}` | `max_over_time((kube_resourcequota{namespace="<ns>",type="used",resource="limits.memory"} / kube_resourcequota{namespace="<ns>",type="hard",resource="limits.memory"})[1d])` | `0...1+` | 8 |
| `kube_resourcequota` hard storage | Потолок storage-квоты | OKD namespace | `kube_resourcequota{namespace="<ns>",type="hard",resource=~"requests.storage|persistentvolumeclaims"}` | `max_over_time(kube_resourcequota{namespace="<ns>",type="hard",resource="requests.storage"}[1d])` | `> 0` | 5.3, 8 |
| `kube_resourcequota` used storage | Использование storage-квоты | OKD namespace | `kube_resourcequota{namespace="<ns>",type="used",resource=~"requests.storage|persistentvolumeclaims"}` | `max_over_time(kube_resourcequota{namespace="<ns>",type="used",resource="requests.storage"}[1d])` | `>= 0` | 5.3, 8 |
| derived `quota_storage_ratio` | `used / hard` по storage | OKD namespace | `kube_resourcequota{namespace="<ns>",type="used",resource=~"requests.storage|persistentvolumeclaims"} / kube_resourcequota{namespace="<ns>",type="hard",resource=~"requests.storage|persistentvolumeclaims"}` | `max_over_time((kube_resourcequota{namespace="<ns>",type="used",resource=~"requests.storage|persistentvolumeclaims"} / kube_resourcequota{namespace="<ns>",type="hard",resource=~"requests.storage|persistentvolumeclaims"})[1d])` | `0...1+` | 8 |

---

### 7.3. Реестр: OKD service / containers

> В OKD «Service» как объект — это про сеть. Здесь под «сервисом» понимаем **наш продукт / компонент**, выделенный лейблами и состоящий из pod / containers.

| **Название метрики** | **Простыми словами** | **К чему относится** | **Базовый расчёт** | **Суточный ряд на 90 дней** | **Типичные числа** | **Где это используется** |
| --- | --- | --- | --- | --- | --- | --- |
| `container_cpu_usage_seconds_total` | Реальное потребление CPU контейнерами | OKD service | `sum by (namespace,pod,container) (rate(container_cpu_usage_seconds_total{namespace="<ns>",container!="",image!=""}[5m]))` | `max_over_time((sum by (namespace,pod) (rate(container_cpu_usage_seconds_total{namespace="<ns>",container!="",image!=""}[5m])))[1d:5m])` | `>= 0` ядер | 5.2, 8 |
| `container_cpu_cfs_throttled_seconds_total` | Сколько времени контейнеру не давали CPU из-за лимита | OKD service | `sum by (namespace,pod,container) (rate(container_cpu_cfs_throttled_seconds_total{namespace="<ns>",container!=""}[5m]))` | `sum by (namespace,pod) (increase(container_cpu_cfs_throttled_seconds_total{namespace="<ns>",container!=""}[1d]))` | важен рост | 5.2, 8 |
| `container_memory_working_set_bytes` | Рабочая память контейнера | OKD service | `sum by (namespace,pod,container) (container_memory_working_set_bytes{namespace="<ns>",container!="",image!=""})` | `max_over_time((sum by (namespace,pod) (container_memory_working_set_bytes{namespace="<ns>",container!="",image!=""}))[1d:5m])` | `0...limit` | 5.2, 8 |
| `kube_pod_container_status_restarts_total` | Перезапуски контейнера | OKD service | `increase(kube_pod_container_status_restarts_total{namespace="<ns>"}[1d])` | `sum by (namespace,pod) (increase(kube_pod_container_status_restarts_total{namespace="<ns>"}[1d]))` | важен рост | 5.2, 8 |
| `kube_pod_container_resource_requests` | Requests для контейнера | OKD service | `sum by (namespace,pod,container,resource,unit) (kube_pod_container_resource_requests{namespace="<ns>",resource=~"cpu|memory"})` | `max_over_time((sum by (namespace) (kube_pod_container_resource_requests{namespace="<ns>",resource="cpu"}))[1d:5m])` | `>= 0` | 5.4, 8 |
| `kube_pod_container_resource_limits` | Limits для контейнера | OKD service | `sum by (namespace,pod,container,resource,unit) (kube_pod_container_resource_limits{namespace="<ns>",resource=~"cpu|memory"})` | `max_over_time((sum by (namespace) (kube_pod_container_resource_limits{namespace="<ns>",resource="memory"}))[1d:5m])` | `>= 0` | 5.4, 8 |
| derived `usage / limit` CPU | Близость фактического CPU к лимиту | OKD service | `sum(rate(container_cpu_usage_seconds_total{namespace="<ns>",container!="",image!=""}[5m])) / clamp_min(sum(kube_pod_container_resource_limits{namespace="<ns>",resource="cpu"}), 0.001)` | `max_over_time((sum(rate(container_cpu_usage_seconds_total{namespace="<ns>",container!="",image!=""}[5m])) / clamp_min(sum(kube_pod_container_resource_limits{namespace="<ns>",resource="cpu"}), 0.001))[1d:5m])` | обычно `0...1+` | 5.2, 8 |
| derived `usage / request` CPU | Насколько usage отличается от request | OKD service | `sum(rate(container_cpu_usage_seconds_total{namespace="<ns>",container!="",image!=""}[5m])) / clamp_min(sum(kube_pod_container_resource_requests{namespace="<ns>",resource="cpu"}), 0.001)` | `max_over_time((sum(rate(container_cpu_usage_seconds_total{namespace="<ns>",container!="",image!=""}[5m])) / clamp_min(sum(kube_pod_container_resource_requests{namespace="<ns>",resource="cpu"}), 0.001))[1d:5m])` | может быть `> 1` | 5.4, 8 |
| derived `working_set / limit` | Близость working set к memory limit | OKD service | `sum(container_memory_working_set_bytes{namespace="<ns>",container!="",image!=""}) / clamp_min(sum(kube_pod_container_resource_limits{namespace="<ns>",resource="memory"}), 1)` | `max_over_time((sum(container_memory_working_set_bytes{namespace="<ns>",container!="",image!=""}) / clamp_min(sum(kube_pod_container_resource_limits{namespace="<ns>",resource="memory"}), 1))[1d:5m])` | `0...1+` | 5.2, 8 |
| `container_fs_usage_bytes` | Использование ephemeral storage | OKD service | `sum by (namespace,pod,container) (container_fs_usage_bytes{namespace="<ns>",container!="",image!=""})` | `max_over_time((sum by (namespace,pod) (container_fs_usage_bytes{namespace="<ns>",container!="",image!=""}))[1d:5m])` | `>= 0` | 5.2, 8 |
| `container_fs_limit_bytes` | Лимит ephemeral storage | OKD service | `sum by (namespace,pod,container) (container_fs_limit_bytes{namespace="<ns>",container!="",image!=""})` | `min_over_time((sum by (namespace,pod) (container_fs_limit_bytes{namespace="<ns>",container!="",image!=""}))[1d:5m])` | `> 0`, если задан | 5.2, 8 |

---

## 8. Правила формирования рекомендаций

В этом разделе описано, **какие рекомендации по ресурсам** можно выдавать на основе метрик из раздела 7: при каком условии и почему это логично.

### 8.1. Общие положения

Это именно класс **«рекомендация / кандидат на изменение»**, а не аварийные алерты.

#### Как читать правила

В каждой строке есть:

* **метрики**
* **условие**
* **рекомендация**
* **почему так**

#### Что такое `<T_...>`

Это настраиваемые пороги.

Рекомендуемые стартовые значения:

* `<T_cpu_target_ratio> = 0.70`
* `<T_mem_target_ratio> = 0.75`
* `<T_disk_target_ratio> = 0.70`

Они означают:

* после изменения пик CPU должен занимать около `70%` ресурса
* пик памяти — около `75%`
* целевая заполненность диска / storage — около `70%`

#### Обязательные guardrails

Рекомендацию на **уменьшение** не выдаём, если:

* SLO деградирует
* есть CPU throttling / steal
* есть swap / OOM / restarts
* есть disk latency bottleneck
* данные неполные или плохого качества

### 8.2. Навигация: CPU / RAM / диск

| **Уровень** | **CPU увеличить** | **CPU уменьшить** | **RAM увеличить** | **RAM уменьшить** | **Disk / storage увеличить** | **Disk / storage уменьшить** |
| --- | --- | --- | --- | --- | --- | --- |
| VM | `R-VM-CPU-UP-01` / `R-VM-CPU-UP-02` | `R-VM-CPU-DOWN-01` | `R-VM-RAM-UP-01` / `R-VM-RAM-UP-02` | `R-VM-RAM-DOWN-01` | `R-VM-DISK-UP-01` / `R-VM-DISK-UP-02` | `R-VM-DISK-DOWN-01` |
| OKD namespace | `R-NS-CPU-UP-01` | `R-NS-CPU-DOWN-01` | `R-NS-RAM-UP-01` | `R-NS-RAM-DOWN-01` | `R-NS-STOR-UP-01` | `R-NS-STOR-DOWN-01` |
| OKD service | `R-SVC-CPU-UP-01` / `R-SVC-CPU-UP-02` | `R-SVC-CPU-DOWN-01` | `R-SVC-RAM-UP-01` / `R-SVC-RAM-UP-02` | `R-SVC-RAM-DOWN-01` | `R-SVC-EPH-UP-01` | `R-SVC-EPH-DOWN-01` |

### 8.3. Таблица: условие → рекомендация → обоснование

| **Код** | **Метрики** | **Условие** | **Рекомендация** | **Почему так** |
| --- | --- | --- | --- | --- |
| `R-VM-CPU-UP-01` | `node_cpu_seconds_total`, `steal` | Пусть `cpu_peak_30d` — пик использования CPU за 30 суток. Если `cpu_peak_30d / <vcpu_current> > <T_cpu_high>` (в суточной модели — `max_w30(VM_CPU_CORES)/max_w30(VM_VCPU_COUNT) > T_cpu_high`), правило срабатывает. | `vcpu_target = max(ceil(cpu_peak_30d / <T_cpu_target_ratio>), <vcpu_current>)` — не ниже текущего размера при статусе «увеличить». | Насыщение по CPU относительно выданных vCPU. |
| `R-VM-CPU-UP-02` | `node_load5`, `node_cpu_seconds_total` | Если `max_w7(load5)/vCPU > T_load_high` при том, что отношение пика CPU к vCPU **ещё не** выше `T_cpu_high` (нет дубля с UP-01), правило срабатывает. | Тот же sizing, что у UP-01: **не ниже** `<vcpu_current>`. | Высокая очередь по load5 при «формально» не максимальном CPU/vCPU. |
| `R-VM-CPU-DOWN-01` | `node_cpu_seconds_total`, `node_load5`, `steal`, swap, disk latency | Если `cpu_peak_30d / <vcpu_current> < <T_cpu_low>` и `max_over_time((node_load5{instance="<vm>"} / <vcpu_current>)[30d]) < <T_load_low>` и нет swap, `steal`, disk bottleneck и деградации SLO, правило срабатывает. | `vcpu_target_raw = ceil(cpu_peak_30d / <T_cpu_target_ratio>)`; затем `vcpu_target = max(vcpu_target_raw, ceil(<vcpu_current> * 0.75), 1)`. Рекомендация: **уменьшить CPU до `vcpu_target` vCPU**, то есть **на `<vcpu_current> - vcpu_target` vCPU**. | Если CPU долго мало относительно выданного размера и нет других узких мест, часть ресурса простаивает. |
| `R-VM-RAM-UP-01` | `node_memory_MemTotal_bytes`, `node_memory_MemAvailable_bytes` | Если `min_over_time(node_memory_MemAvailable_bytes{instance="<vm>"}[7d]) < <T_mem_avail_bytes>` (в суточной модели — `min_w7(VM_MEM_AVAIL) < T_MEM_AVAIL_MIN_EFFECTIVE`), правило срабатывает. | Пусть `mem_used_peak_30d` — пик использованной памяти за 30 суток. `ram_target = max(ceil(mem_used_peak_30d / <T_mem_target_ratio>), <ram_current>)` — не ниже текущего размера, чтобы статус «увеличить» не сочетался с отрицательной Δ. | Низкий запас `MemAvailable` — явный сигнал, что свободной памяти мало относительно порога. |
| `R-VM-RAM-UP-02` | `node_memory_MemTotal_bytes`, `node_vmstat_pswpout` | Если `max_w30(VM_SWAP_OUT) > <T_vm_swap_out_min>` (sustained swap-out выше шума), правило срабатывает. | `ram_target = max(ceil(mem_used_peak_30d / <T_mem_target_ratio>), ceil(<ram_current> * <K_vm_ram_swap_up_min_ratio>))` с типичным `<K_vm_ram_swap_up_min_ratio>=1.05`. Минимальный множитель гарантирует положительную дельту в сайзинге, если только отношение пик/цель не дало прироста. | Swap-out — симптом давления на RAM; правило отделено от низкого `MemAvailable`, чтобы условия и sizing были однозначны. |
| `R-VM-RAM-DOWN-01` | `node_memory_MemTotal_bytes`, `node_memory_MemAvailable_bytes` | Если `mem_used_peak_30d / <ram_current> < <T_mem_low>`, SLO стабилен (в формуле БД — без отдельной проверки swap: при срабатывании правил «увеличить RAM» даунсайз по той же оси отбрасывается движком). | `ram_target_raw = ceil(mem_used_peak_30d / <T_mem_target_ratio>)`; затем `ram_target = max(ram_target_raw, ceil(<ram_current> * 0.85))`. Рекомендация: **уменьшить RAM до `ram_target_rounded`**, то есть **на `<ram_current> - ram_target_rounded`**. | Большой устойчивый запас памяти — кандидат на уменьшение; память режем осторожно (safe-step 0.85). |
| `R-VM-DISK-UP-01` | `node_filesystem_size_bytes`, `node_filesystem_avail_bytes` | Если `avail / size < <T_disk_low>` (мало свободного места за 30 суток). | `disk_target = max(ceil(fs_used_peak_30d / <T_disk_target_ratio>), <disk_current>)`. | Мало места «сейчас» — отдельно от прогноза. |
| `R-VM-DISK-UP-02` | `node_filesystem_size_bytes`, прогноз `predict_linear` | Если прогноз использования достигает критического запаса по `T_disk_low` (в БД — `VM_FS_USED_LIN90_FORECAST`). | `disk_target = max(ceil(max(fs_used_peak_30d, fs_used_forecast) / <T_disk_target_ratio>), <disk_current>)`. | Рост по тренду — отдельное правило от «мало avail». |
| `R-VM-DISK-DOWN-01` | `node_filesystem_size_bytes`, `node_filesystem_avail_bytes` | Если `fs_used_peak_90d / <disk_current> < <T_disk_low_for_down>` и тренд плоский, правило срабатывает. | `disk_target = ceil(fs_used_peak_90d / <T_disk_target_ratio>)`. Рекомендация: **при следующем цикле / миграции использовать диск `disk_target_rounded` вместо `<disk_current>`**, то есть **уменьшение на `<disk_current> - disk_target_rounded`**. | Уменьшать диск on-line на VM часто нельзя; это рекомендация на следующий цикл. |
| `R-NS-CPU-UP-01` | `kube_resourcequota` CPU hard/used | Если `max_over_time((used_cpu / hard_cpu)[30d]) > <T_quota_high>`, правило срабатывает. | `hard_cpu_target = max(ceil(max_over_time(used_cpu[30d]) / <T_cpu_target_ratio>), hard_cpu_current)`. | Квота у потолка; цель не ниже текущего hard при «увеличить». |
| `R-NS-CPU-DOWN-01` | `kube_resourcequota` CPU hard/used | Если `max_over_time((used_cpu / hard_cpu)[30d]) < <T_quota_low>` и нет планов роста, правило срабатывает. | `hard_cpu_target_raw = ceil(max_over_time(used_cpu[30d]) / <T_cpu_target_ratio>)`; `hard_cpu_target = max(hard_cpu_target_raw, ceil(hard_cpu_current * 0.75))`. Рекомендация: **уменьшить `ResourceQuota.limits.cpu` до `hard_cpu_target`**, то есть **на `hard_cpu_current - hard_cpu_target`**. | Завышенный `hard` держит слишком большой административный запас. |
| `R-NS-RAM-UP-01` | `kube_resourcequota` memory hard/used | Если `max_over_time((used_mem / hard_mem)[30d]) > <T_quota_high>`, правило срабатывает. | `hard_mem_target = max(ceil(max_over_time(used_mem[30d]) / <T_mem_target_ratio>), hard_mem_current)`. | Аналогично CPU: при «увеличить» цель не ниже текущего hard. |
| `R-NS-RAM-DOWN-01` | `kube_resourcequota` memory hard/used | Если `max_over_time((used_mem / hard_mem)[30d]) < <T_quota_low>` и нет планов роста, правило срабатывает. | `hard_mem_target_raw = ceil(max_over_time(used_mem[30d]) / <T_mem_target_ratio>)`; затем `hard_mem_target = max(hard_mem_target_raw, ceil(hard_mem_current * 0.85))`. Рекомендация: **уменьшить `ResourceQuota.limits.memory` до `hard_mem_target`**, то есть **на `hard_mem_current - hard_mem_target`**. | Освобождаем общий бюджет кластера, если квота явно завышена. |
| `R-NS-STOR-UP-01` | `kube_resourcequota` storage hard/used | Если `max_over_time((used_storage / hard_storage)[30d]) > <T_quota_high>`, правило срабатывает. | `hard_storage_target = max(ceil(max_over_time(used_storage[30d]) / <T_disk_target_ratio>), hard_storage_current)`. | Storage-квота у потолка; цель не ниже текущего hard. |
| `R-NS-STOR-DOWN-01` | `kube_resourcequota` storage hard/used | Если `max_over_time((used_storage / hard_storage)[60d]) < <T_quota_storage_low>` и нет планов роста, правило срабатывает. | `hard_storage_target = ceil(max_over_time(used_storage[60d]) / <T_disk_target_ratio>)`. Рекомендация: **уменьшить `ResourceQuota.requests.storage` до `hard_storage_target`**, то есть **на `hard_storage_current - hard_storage_target`**. | Если storage-квота долго почти не используется, потолок можно уменьшить. |
| `R-SVC-CPU-UP-01` | `container_cpu_usage_seconds_total`, `kube_pod_container_resource_limits` | Если `cpu_peak_30d / sum(limits.cpu) > <T_near_cpu_limit>`. | `cpu_limit_target = max(cpu_peak_30d / <T_cpu_target_ratio>, cpu_limit_current)` (без лишнего ceil на дробных лимитах — см. калькулятор). | Близость к лимиту по usage. |
| `R-SVC-CPU-UP-02` | `container_cpu_cfs_throttled_seconds_total`, limits | Если заметный throttling при ненулевом CPU limit. | Тот же sizing, что UP-01: **не ниже** текущего limit. | Throttling вынесен из OR внутри UP-01 в отдельное правило. |
| `R-SVC-CPU-DOWN-01` | `container_cpu_usage_seconds_total`, `kube_pod_container_resource_limits`, throttling | Если `max_over_time((sum(rate(container_cpu_usage_seconds_total{namespace="<ns>",container!="",image!=""}[5m])) / clamp_min(sum(kube_pod_container_resource_limits{namespace="<ns>",resource="cpu"}), 0.001))[30d:5m]) < <T_cpu_low>` и нет throttling и деградации SLO, правило срабатывает. | `cpu_limit_target_raw = ceil(cpu_peak_30d / <T_cpu_target_ratio>)`; `cpu_limit_target = max(cpu_limit_target_raw, ceil(cpu_limit_current * 0.75))`. Рекомендация: **уменьшить суммарный CPU limit сервиса до `cpu_limit_target`**, то есть **на `cpu_limit_current - cpu_limit_target`**. | Если сервис долго использует малую долю лимита и не троттлится, лимит может быть завышен. |
| `R-SVC-RAM-UP-01` | `container_memory_working_set_bytes`, `kube_pod_container_resource_limits` | Пусть `mem_peak_30d = max_over_time((sum(container_memory_working_set_bytes{namespace="<ns>",container!="",image!=""}))[30d:5m])`. Если `mem_peak_30d / sum(limits.memory) > <T_near_mem_limit>`, правило срабатывает. | `mem_limit_target = ceil(mem_peak_30d / <T_mem_target_ratio>)`. Рекомендация: **увеличить суммарный memory limit сервиса до `mem_limit_target`**, то есть **на `mem_limit_target - mem_limit_current`**. | Если `working_set` долго рядом с лимитом, следующий шаг часто — OOM. |
| `R-SVC-RAM-UP-02` | restarts (`kube_pod_container_status_restarts_total`) + текущий limit | Если `max_over_time(restarts_per_day[7d]) > <T_restarts_mem_per_day>`, правило срабатывает. | Чтобы рекомендация была “с цифрами” даже при низком `working_set`, задаём нижнюю границу: `mem_limit_target = max( ceil(mem_peak_30d / <T_mem_target_ratio>), mem_limit_current * <K_ram_restart_step> )`. Рекомендация: **увеличить memory limit** минимум на этот шаг. | Рестарты — симптом (часто OOMKilled). Даже если пики `working_set` не выглядят критично, нужно дать запас и параллельно разбирать причину рестартов. |
| `R-SVC-RAM-DOWN-01` | `container_memory_working_set_bytes`, `kube_pod_container_resource_limits`, restarts | Если `max_over_time((sum(container_memory_working_set_bytes{namespace="<ns>",container!="",image!=""}) / clamp_min(sum(kube_pod_container_resource_limits{namespace="<ns>",resource="memory"}), 1))[30d:5m]) < <T_mem_low>` и нет OOM / restarts и SLO стабилен, правило срабатывает. | `mem_limit_target_raw = ceil(mem_peak_30d / <T_mem_target_ratio>)`; `mem_limit_target = max(mem_limit_target_raw, ceil(mem_limit_current * 0.85))`. Рекомендация: **уменьшить суммарный memory limit сервиса до `mem_limit_target`**, то есть **на `mem_limit_current - mem_limit_target`**. | Если working set долго далёк от лимита и нет симптомов нехватки памяти, limit может быть завышен. |
| `R-SVC-EPH-UP-01` | `container_fs_usage_bytes`, `container_fs_limit_bytes` | Если лимит задан и `max_over_time((sum(container_fs_usage_bytes{namespace="<ns>",container!="",image!=""}) / clamp_min(sum(container_fs_limit_bytes{namespace="<ns>",container!="",image!=""}),1))[30d:5m]) > <T_fs_ratio>`, правило срабатывает. | `eph_target = ceil(fs_peak_30d / <T_disk_target_ratio>)`. Рекомендация: **увеличить суммарный ephemeral storage limit до `eph_target`**, то есть **на `eph_target - eph_current`**. | При заполнении ephemeral storage pod может быть эвикчен или потерять возможность писать. |
| `R-SVC-EPH-DOWN-01` | `container_fs_usage_bytes`, `container_fs_limit_bytes` | Если лимит задан и `max_over_time((sum(container_fs_usage_bytes{namespace="<ns>",container!="",image!=""}) / clamp_min(sum(container_fs_limit_bytes{namespace="<ns>",container!="",image!=""}),1))[30d:5m]) < <T_fs_low>`, и нет риска роста логов/временных файлов, правило срабатывает. | `eph_target_raw = ceil(fs_peak_30d / <T_disk_target_ratio>)`; `eph_target = max(eph_target_raw, ceil(eph_current * 0.75))`. Рекомендация: **уменьшить суммарный ephemeral storage limit до `eph_target`**, то есть **на `eph_current - eph_target`**. | Слишком большой ephemeral limit снижает плотность размещения на нодах. |

### 8.4. Правила-блокировки и уточнения

#### Для VM

* Если высокий `steal`, то автоматическое увеличение CPU не считаем финальным вердиктом: сначала проверяем гипервизор / oversubscription.
* Если высока disk latency, то уменьшение CPU или RAM блокируем.
* Если сработало правило увеличения RAM (`R-VM-RAM-UP-01` или `R-VM-RAM-UP-02`), рекомендацию на уменьшение RAM для той же VM не показываем и не учитываем в сайзинге (см. `dropContradictingSizingRecs` в коде).
* При выборе **одного** правила-победителя на ось CPU/RAM/disk для To-Be: если на оси остались и UP, и DOWN (аномалия), предпочтение у кода `*-UP-*` (`ResourceSizingCalculator`, merge победителей).
* Если есть network errors / drops, рекомендации по CPU/RAM даём с пониженной уверенностью.

#### Для OKD namespace

* Если квота близка к потолку, но `requests/limits` внутри namespace явно завышены, возможны два направления:
  * увеличить quota
  * уменьшить суммарные заявки внутри namespace

#### Для OKD service

* Для CPU важнее throttling и latency, чем «usage/limit».
* Для memory важнее `working_set`, OOM и restarts.
* Для workload с HPA / VPA рекомендации на уменьшение проверяем отдельно, чтобы не сломать autoscaling.

### 8.5. Формат итоговой рекомендации

Итог одной рекомендации выдаём в формате:

```text
Resource recommendation:
Level: VM | OKD namespace | OKD service
Object: <name>
Rule: <rule_code>
Current: <current_value>
Observed peak: <peak_value>
Target ratio: <target_ratio>
Recommended target: <target_value>
Recommended change: <delta_value>
Confidence: <high|medium|low>
Blocked by: <none|list>
Notes: <short explanation>
```

Пример:

```text
Resource recommendation:
Level: VM
Object: vm-01
Rule: R-VM-CPU-UP-01
Current: 4 vCPU
Observed peak: 3.6 cores
Target ratio: 0.70
Recommended target: 6 vCPU
Recommended change: +2 vCPU
Confidence: medium
Blocked by: none
Notes: check steal before applying
```
 
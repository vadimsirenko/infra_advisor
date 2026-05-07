# Спецификация системы (InfraAdvisor)

Навигация:

- оглавление документации: `INDEX.md`
- архитектура: `ARCHITECTURE.md`
- локальный запуск: `LOCAL_RUN.md`
- env: `ENV.md`

---

## Как читать этот документ (если вы новичок)

1) Прочитайте **§1–§3** (зачем система и что она делает).  
2) Потом посмотрите **архитектуру** (`ARCHITECTURE.md`) — станет понятнее “как течёт данные”.  
3) Если нужно внедряться глубже — смотрите разделы про **БД**, **API** и **UI**.

---

# Система мониторинга и анализа ресурсов — Постановка на проект

---

## 1. Цель проекта

Разработать автоматизированную систему ежедневного сбора, хранения и визуализации метрик инфраструктуры с формированием рекомендаций по оптимизации выделенных ресурсов (CPU, RAM, Disk).

Система решает задачу DevOps-команд и аналитиков — иметь историческую картину потребления ресурсов по каждому сервису и получать готовые рекомендации по масштабированию без ручного анализа. Дополнительно обеспечивает мониторинг активности пользователей через Keycloak в разрезе продуктов, контуров и логинов.

**Ожидаемые результаты использования (в терминах ценности):**

- Единое место конфигурации продуктов, контуров, сервисов, каталога метрик и правил рекомендаций с сохранением в PostgreSQL и доступом через REST API и веб-интерфейс.
- Согласованные во времени срезы метрик «на день» для инфраструктурных сервисов (OKD, VM, Docker) и отдельный контур данных для Keycloak на уровне продукта/контура и пользователя.
- Возможность объяснить рекомендации: какие метрики и за какой период вошли в расчёт, какая политика агрегации применена, какие правила сработали (в т.ч. несколько одновременно) и с каким контекстом формул.
- Эксплуатационная прозрачность: ручной и фоновый запуск коллекторов, история запусков, учёт области сбора и длительности операций.

**Вне зоны ответственности системы (на уровне постановки):** не заменяет полноценный APM/логирование; не выполняет автоматическое изменение квот кластера или ВМ; не хранит сырые временные ряды Prometheus целиком — только агрегаты за сутки согласно политике метрики; не является SSO-провайдером (аутентификация пользователей UI/API в постановке не детализируется, если не оговорено отдельно).

---

## 2. Целевая аудитория

| Роль | Задача | Ключевые функции системы для роли |
|---|---|---|
| DevOps-инженер | Мониторинг состояния инфраструктуры, настройка сбора метрик | Просмотр дашборда и сервисов, настройка шаблонов сбора по сервису, запуск коллекторов и анализ журнала, проверка переменных подстановки и PromQL/Keycloak-шаблонов |
| Системный аналитик | Анализ потребления ресурсов, анализ активности пользователей, формирование отчётов | Фильтрация по продукту/контуру/датам, графики и таблицы по сервису, пивот и сводка Keycloak, экспорт в Excel, интерпретация статусов рекомендаций |
| Администратор | Управление сервисами, конфигурациями, правилами рекомендаций | CRUD продуктов и привязок к контурам, каталог метрик, правила с приоритетами, включение/выключение конфигов сбора и Keycloak-метрик на продукте |

Для всех ролей предполагается работа через браузер (SPA) и/или интеграция внешних систем с REST API там, где это не противоречит политике безопасности организации.

---

## 3. Функциональные требования

### 3.0 Назначение функциональных требований, границы и группы возможностей

Данный раздел задаёт **что** система должна уметь с точки зрения пользователя и данных, без привязки к конкретным именам классов (детали реализации — в разделах 5, 9, 11).

**Границы системы:**

| Входит в систему | Не входит (или остаётся на стороне эксплуатации) |
|---|---|
| Учёт продуктов, контуров, сервисов, каталога метрик, конфигураций сбора, правил рекомендаций | Доступность и SLA внешних Prometheus, Keycloak, сети между коллектором и источниками |
| Ежедневный (по расписанию) и ручной сбор агрегатов за прошедшие сутки | Хранение полной гранулярности исходных scrape-данных Prometheus |
| Вычисление и отображение рекомендаций по настраиваемым формулам | Автоматическое применение изменений в манифестах OKD / настройках ВМ |
| UI и API для анализа и экспорта | Обучение пользователей и процесс согласования изменений вне системы |

**Группы функций (сквозная трассировка к разделам спецификации):**

| Группа | Суть | Где раскрыто |
|---|---|---|
| Мастер-данные и конфигурация | Справочники, связи продукт–контур–сервис, каталог метрик, шаблоны запросов, правила | §3.6, §6 шаг 1, §7.7, §8 |
| Сбор и запись | Коллекторы, календарь дат, агрегация, запись в `metrics` / `app_metrics` | §3.1–3.3, §3.7, §5.2, §6 шаги 2–5 |
| Аналитика и рекомендации | Период анализа, политики агрегации, приоритет правил, статусы | §3.2, §3.4, §6 шаг 6 |
| Представление и отчёты | Дашборды, детализация, Keycloak, экспорт | §3.5, §7 |

### 3.1 Источники данных и метрики

#### Переменные подстановки шаблонов

Шаблоны запросов (`default_request_template` в каталоге метрик и `request_data` в конфиге сбора) могут содержать переменные, которые автоматически подставляются при выполнении запроса. **В Java-бэкенде** подстановка в строках JSON выполняется **`JsonMerge.replaceInJsonStrings`** после сборки карты переменных (см. `MetricLoadService.buildTemplateVars`); в UI при предпросмотре — **`InfraMapping`** и родственная логика.

| Переменная | Источник | Описание |
|---|---|---|
| `{container}` | `container.code` | Код контейнера (цель сбора / идентификатор) |
| `{namespace}` | `okd.namespace` (цепочка `collect_target` → контейнер/OKD) | Namespace кластера для OKD-контекста; для квот **`infra_type=okd`** — из строки **`okd`**, связанной с `collect_target` |
| `{hostname}` | `container.name` / `virtual_machine.(ip \| host_name)` | Отображаемое имя: для контейнера — `container.name`; для VM — host/ip из инвентаря |
| `{node-exporter-port}` | env `NODE_EXPORTER_PORT` (default 9100) | node-exporter-port — порт экспортера метрик на хосте |
| `{realm}` | `product_environment.keycloak_realm` | Keycloak realm в паре продукт–контур (только для метрик `infra_type='keycloak'`) |

Приоритет шаблона: `container_collect_config.request_data` (индивидуальный) > `metric_catalog.default_request_template` (по умолчанию).

#### OKD / Kubernetes (через Prometheus)

**Связь с environment:** OKD namespace задаётся в объекте **OKD**, который принадлежит **`product_environment`** (окружению приложения) и определяет область выборки метрик для OKD.

| Метрика | Стандартный PromQL-шаблон | Описание |
|---|---|---|
| CPU Usage (cores) | `sum by (namespace,pod,container) (rate(container_cpu_usage_seconds_total{namespace="{namespace}",container!="" ,container="{container}"}[5m]))` | Реальное потребление CPU в **ядрах** (методология §7.3) |
| CPU Throttling (s) | `rate(container_cpu_cfs_throttled_seconds_total{namespace="{namespace}",container!="" ,container="{container}"}[5m])` | Троттлинг CPU из‑за лимита (методология §7.3) |
| RAM Working Set | `sum by (namespace,pod,container) (container_memory_working_set_bytes{namespace="{namespace}",container!="" ,container="{container}"})` | Рабочая память контейнера (методология §7.3) |
| Restarts (per day) | `sum by (namespace,pod) (increase(kube_pod_container_status_restarts_total{namespace="{namespace}"}[1d]))` | Перезапуски за сутки (методология §7.3) |
| CPU Requests | `sum by (namespace,pod,container,resource,unit) (kube_pod_container_resource_requests{namespace="{namespace}",container="{container}",resource=~"cpu|memory"})` | Requests контейнера (методология §7.3) |
| CPU/RAM Limits | `sum by (namespace,pod,container,resource,unit) (kube_pod_container_resource_limits{namespace="{namespace}",container="{container}",resource=~"cpu|memory"})` | Limits контейнера (методология §7.3) |
| Ephemeral FS Usage | `sum by (namespace,pod,container) (container_fs_usage_bytes{namespace="{namespace}",container!="" ,container="{container}"})` | Заполнение writable слоя контейнера (методология §7.3) |
| Ephemeral FS Limit | `sum by (namespace,pod,container) (container_fs_limit_bytes{namespace="{namespace}",container!="" ,container="{container}"})` | Лимит ephemeral storage (если задан) (методология §7.3) |

#### Виртуальные машины (через Prometheus / Node Exporter)

Для VM: запросы должны фильтровать по `instance="{hostname}:{node-exporter-port}"` (порт берётся из env `NODE_EXPORTER_PORT`, по умолчанию 9100).

| Метрика | Стандартный PromQL-шаблон | Описание |
|---|---|---|
| CPU Usage (cores) | `sum by (instance) (rate(node_cpu_seconds_total{instance="{hostname}:{node-exporter-port}",mode!="idle"}[5m]))` | CPU в ядрах (методология §7.1) |
| Load5 | `node_load5{instance="{hostname}:{node-exporter-port}"}` | Очередь на CPU / saturation (методология §7.1) |
| CPU Steal (cores) | `sum by (instance) (rate(node_cpu_seconds_total{instance="{hostname}:{node-exporter-port}",mode="steal"}[5m]))` | Steal time (для VM) (методология §7.1) |
| RAM Total | `node_memory_MemTotal_bytes{instance="{hostname}:{node-exporter-port}"}` | Паспортная RAM (методология §7.1) |
| RAM Available | `node_memory_MemAvailable_bytes{instance="{hostname}:{node-exporter-port}"}` | Доступная память (методология §7.1) |
| Swap out rate | `rate(node_vmstat_pswpout{instance="{hostname}:{node-exporter-port}"}[5m])` | Признак нехватки RAM (методология §7.1) |
| FS Free bytes | `node_filesystem_avail_bytes{instance="{hostname}:{node-exporter-port}",mountpoint="/",fstype!~"tmpfs|overlay"}` | Запас места (пример для `/`) (методология §7.1) |
| FS Free inodes | `node_filesystem_files_free{instance="{hostname}:{node-exporter-port}",mountpoint="/"}` | Запас inode (пример для `/`) (методология §7.1) |
| Disk busy (rough) | `rate(node_disk_io_time_seconds_total{instance="{hostname}:{node-exporter-port}"}[5m])` | Дым по диску (лучше дополнять latency) (методология §7.1) |

#### Docker-сервисы

В актуальной методологии (`Methodology.md`) базовые формулы описаны для **OKD** и **VM**. Docker-метрики как отдельный источник/тип в постановке не используются — старые примеры PromQL удалены во избежание расхождений.

#### Keycloak (через REST API / Events)

| Метрика | Код | Описание |
|---|---|---|
| LOGIN | `KC_LOGIN` | Количество входов за день |
| LOGIN_ERROR | `KC_LOGIN_ERROR` | Количество ошибок входа за день |
| LOGOUT | `KC_LOGOUT` | Количество выходов за день |

Метрики Keycloak **не привязаны к сервисам** — они относятся к продукту и контуру. Хранятся в таблице `app_metrics` в двух разрезах:
- **Агрегат продукт/контур / день** (`login=''`) — суммарная активность за день
- **Пользователь / день** (`login='<логин>'`) — детализация по конкретному пользователю

Шаблон запроса для Keycloak-метрик может содержать переменную `{realm}`, которая подставляется из поля `keycloak_realm` строки **`product_environment`**.

Пример `default_request_template` для Keycloak-метрики:
```json
{"event_type": "LOGIN", "url_template": "/admin/realms/{realm}/events"}
```

### 3.2 Политики агрегации метрик

Каждая метрика каталога имеет поле `aggregation`, определяющее способ вычисления итогового значения за период. **Одна и та же политика применяется:**
- при свёртке нескольких записей в БД за выбранный интервал в **правилах рекомендаций** (запрос агрегатов для `POST /analyze`, **`AnalysisService`**);
- при построении **графиков на странице детализации сервиса** (несколько точек на одну дату сводятся по политике метрики).

**Дополнительно для Prometheus:** при **`POST /metric/load`** несколько временных рядов в ответе `query_range` на один timestamp сворачиваются по полю **`response_parse.per_timestamp_reduce`** (`max` \| `min` \| `avg` \| `last`) — это **отдельно** от политики `aggregation` каталога (она задаёт смысл «одно число за период анализа» уже по сохранённым точкам). Фоновый ежесуточный Python-коллектор в данный репозиторий **не входит**; плановый сбор может выполняться внешним заданием, вызывающим **`POST /metric/load`** по расписанию.

| Политика | Значение |
|---|---|
| `max` | Максимум за период (по умолчанию для CPU/RAM usage) |
| `min` | Минимум за период |
| `avg` | Среднее за период |
| `last` | Последнее значение за период (по времени `ts`; в коллекторе — последняя точка ряда `query_range`) |

**Правило выбора политики (практика):**
- **Метрики “использование/нагрузка”** (CPU usage, RAM usage, disk busy и т.п.) чаще всего агрегируются как **`max`** или **`min`** (в зависимости от смысла метрики), чтобы не потерять пики/просадки.
- **Метрики “выделено/назначено/лимит/квота/размер”** (то есть конфигурация, а не поведение) агрегируются как **`last`**, чтобы в отчётах и анализе за диапазон показывать **актуальное значение на конец выбранного периода**.

Коды метрик “выделенных ресурсов”, которые должны иметь `aggregation = last`:

- **`okd_container`**: `CPU_REQUESTS`, `RAM_REQUESTS`, `CPU_LIMITS`, `RAM_LIMITS`, `FS_LIMIT`
- **`okd`**: `NS_QUOTA_CPU_HARD`, `NS_QUOTA_MEM_HARD`, `NS_QUOTA_STOR_HARD`
- **`vm`**: `VM_VCPU_COUNT`, `VM_MEM_TOTAL`, `VM_FS_SIZE`
- **`docker`**: `CPU_LIMITS`, `RAM_LIMITS`, `FS_LIMIT`

### 3.3 Хранение данных

- Глубина хранения: **2 года**
- Периодичность сбора: **1 раз в сутки** (агрегация данных за предыдущие сутки)
- Все метрики хранятся в агрегированном виде согласно политике метрики
- Ошибки и недоступность сервисов логируются отдельно

**Разделение таблиц для хранения результатов:**

| Таблица | Ключ | Используется для |
|---|---|---|
| `collect_target` | `id` + ровно одна ссылка (`container_id` \| `virtual_machine_id` \| `okd_id`) + `infra_type` | Единая цель сбора Prometheus-метрик (контейнер / ВМ / OKD) |
| `metrics` | `(ts, collect_target_id, metric_id)` | Временной ряд значений; FK на `collect_target` (не смешиваем id разных сущностей в одном поле) |
| `app_metrics` | `(activity_date, product_environment_id, metric_id, login, realm, url)` | Keycloak-метрики в разрезе пары продукт+контур (`product_environment`) — агрегат (`login=''`) и детализация по пользователям |

**Шаблон Prometheus-метрики** (`metric_catalog.default_request_template`, поверх него merge `*_collect_config.request_data`): поле **`query`**; опционально **`response_parse`**: `result_kind` (`matrix` \| `vector`), `series.mode` = `label_match` и `series.label_match` (имя лейбла → ожидаемое значение; поддерживаются плейсхолдеры `{container}`, `{namespace}`, … после подстановки из БД), `per_timestamp_reduce` = `max` \| `min` \| `avg` \| `last` при нескольких сериях на один timestamp. Загрузка в `metrics`: **`POST /metric/load`**.

### 3.4 Рекомендации по ресурсам

На основе собранных метрик система автоматически формирует рекомендацию для каждого сервиса.

#### Итоговые статусы рекомендаций

| Статус | Описание |
|---|---|
| ✅ Ресурсов достаточно | Все формулы в норме |
| ⬆️ Рекомендовано добавление CPU | Формула по CPU вернула `true` |
| ⬆️ Рекомендовано добавление памяти | Формула по RAM вернула `true` |
| ⬇️ Рекомендовано уменьшение CPU | Формула по CPU вернула `true` |
| ⬇️ Рекомендовано уменьшение памяти | Формула по RAM вернула `true` |
| ⚠️ Проверить безопасность | Правило security_review вернула `true` |
| ℹ️ Нет данных | Метрики за период отсутствуют |

#### Правила рекомендаций — настраиваемые формулы

Правила хранятся в БД и настраиваются через UI без перекомпиляции кода. Каждое правило привязано к **типу инфраструктуры** и содержит **формулу** с кодами метрик из каталога.

**Формат правила:**

```json
{
  "name": "Рекомендовано добавление CPU",
  "infra_type": "okd",
  "result_status": "add_cpu",
  "formula": "CPU_USAGE / CPU_LIMITS > 0.85",
  "description": "Если использование CPU превышает 85% от лимита",
  "priority": 10,
  "enabled": true
}
```

**Примеры формул:**

| Инфраструктура | Формула | Рекомендация |
|---|---|---|
| OKD | `CPU_USAGE / CPU_LIMITS > 0.85` | Добавить CPU |
| OKD | `CPU_USAGE / CPU_LIMITS < 0.20 AND RAM_USAGE / RAM_LIMITS < 0.20` | Уменьшить CPU/RAM |
| OKD | `RAM_USAGE / RAM_LIMITS > 0.85` | Добавить RAM |
| OKD | `CPU_THROTTLE_PCT > 50` | Добавить CPU (тротлинг) |
| OKD | `OOM_KILLS > 0` | Добавить RAM (OOMKilled) |
| VM | `RAM_USAGE / RAM_LIMITS > 0.90` | Добавить RAM |
| VM | `HDD_MAX_PCT > 80` | Расширить диск |
| Docker | `CPU_USAGE / CPU_LIMITS > 0.85` | Добавить CPU |
| Keycloak | `KC_LOGIN_ERROR > 50` | Аномальный рост ошибок входа |
| Keycloak | `KC_LOGIN_ERROR / KC_LOGIN > 0.10` | Высокая доля ошибок входа |

**Поддерживаемые операторы формул:**

| Оператор | Значение |
|---|---|
| `>`, `<`, `>=`, `<=`, `==` | Сравнение числовых значений |
| `AND`, `OR`, `NOT` | Логические операторы |
| `+`, `-`, `*`, `/` | Арифметические операции над метриками |

**Порядок вычисления:**
1. Система получает агрегированные значения метрик за период для сервиса (применяя политику `aggregation` каждой метрики)
2. Если для контейнера метрика отключена (`container_collect_config.enabled = false`), правило, использующее эту метрику в формуле, **не применяется** (формула не получает значение и не срабатывает)
3. Подставляет значения метрик по кодам из каталога в контекст формулы
4. Для каждого **включённого** правила с непустой формулой и совпадающим `infra_type` вычисляется результат (`true` / `false`) через безопасный AST-вычислитель (**`com.infraadvisor.service.FormulaEvaluator`**)
5. **Все** правила, вернувшие `true`, попадают в список рекомендаций сервиса (в API — массив `recommendations`; в UI дашборда и детализации сервиса может отображаться **несколько** иконок/строк — по одной на сработавшее правило)
6. Порядок выборки правил из БД: `ORDER BY infra_type, priority` — поле **`priority`** (меньше — важнее) задаёт порядок обхода при проверке; итоговый список сработавших правил в ответе API дополнительно сортируется по `rule_id`
7. Для упорядочивания сервисов в общей выдаче `POST /analyze` используются признак наличия срабатываний и числовой **`load_score`** (вклад каждого сработавшего правила зависит от его `priority`)
8. Если ни одно правило не сработало — список рекомендаций пуст; в интерфейсе отображается отсутствие срабатываний (блок «всё в норме» на детализации сервиса при пустом списке рекомендаций)

### 3.5 Визуализация и отчётность

- Представление в виде **графиков** (временные ряды метрик)
- Представление в виде **таблиц** (сводные данные по сервисам)
- **Пивот-таблица активности Keycloak** (строки = Продукт/URL, столбцы = даты)
- Фильтрация по продукту, контуру, типу инфраструктуры, дате, метрике, пользователю
- **Экспорт в Excel** (xlsx) для таблиц активности Keycloak

**Дополнительные требования к представлению данных:**

- **Согласованность фильтров:** фильтры продукт/контур/тип инфраструктуры/диапазон дат на дашборде и в списке сервисов должны определять один и тот же набор сервисов и тот же временной интервал для вычисления рекомендаций в рамках сессии пользователя (переходы по ссылкам сохраняют контекст дат там, где это указано в §7).
- **Индикация отсутствия данных:** при пустом результате за период пользователь видит явное состояние «нет данных», а не пустой экран без пояснения; для рекомендаций допускается отдельный статус «Нет данных» (см. §3.4).
- **Читаемость единиц:** в таблицах и подсказках отображаются единицы измерения метрики из каталога (`unit`), чтобы сравнение лимитов и usage было однозначным.
- **Производительность восприятия:** при большом числе дат в пивоте Keycloak обеспечивается горизонтальная прокрутка с фиксированными заголовками (см. §7.4); экспорт в Excel дублирует отображаемые срезы для офлайн-анализа.

### 3.6 Справочники, конфигурация и целостность данных

**Требования к мастер-данным (и как это отражено в PostgreSQL):**

- **Приложение (Application)** — **таблица** `product`; код уникален. Keycloak **realm** на уровне отдельного поля у продукта **не** хранится: realm задаётся **в паре продукт–контур** в `product_environment.keycloak_realm`.
- **Тип контура (ContourType)** — **таблица** `environment` (`id`, `code`, `name`). Справочник в UI **только для чтения** (см. §7.7). У **`container`** есть FK **`product_id` → product`, но **нет** FK на **`environment`** и **`product_environment`**; принадлежность к контуру задаётся транзитивно (см. цепочки §3.1, §8).
- **Окружение приложения** — **таблица** `product_environment` (в старых текстах иногда обозначалось как *app_environment* — то же самое), уникальность `(product_id, environment_id)`. В **одной строке** остаётся поле **Keycloak** в паре продукт–контур: `keycloak_realm` (базовый URL Keycloak — в конфигурации приложения, не в таблице). **OKD** и **виртуальные машины** вынесены в дочерние таблицы (см. §8): `okd` (не более одной записи на **`product_environment`**, поле `namespace`), `virtual_machine` (ноль и более строк: `host_name`, `ip` на **`product_environment`**), `okd_pod` (ноль и более строк: **на** `okd` и **на** `container` **указывает только** `okd_pod` — со стороны `container` к `okd_pod` **нет** FK и коллекции; лимиты CPU/RAM **не** хранятся в `okd_pod` — берутся из метрик). В JSON API по-прежнему используются вложенные объекты `okd` (в т.ч. `pods[]` с `container_id`) и `virtual_machine[]`; при необходимости обратной совместимости допускаются **псевдонимы** полей `okd_namespace` / `vm_namespace` (сериализация из нормализованных таблиц, не отдельные колонки БД).
- **OKD, Pod** — **namespace** кластера хранится в **`okd`**. **Привязка** ворклода к **контейнеру** мониторинга — в **`okd_pod`** (только `okd_id`, `container_id`): единственный внешний ключ **на** таблицу **`container` среди OKD-ссылок** — `okd_pod.container_id`; **сущность `container` на `okd_pod` не ссылается** (в ORM — только `OkdPod` → `MonitoredService`; у `MonitoredService` **нет** `OneToMany` на `OkdPod`). **Временные ряды** метрик по-прежнему идут через `container_collect_config` и **`metrics.collect_target_id`** → `collect_target` с **`container_id`** (тип `okd_container`), а не через `okd_pod`.
- **Контейнер мониторинга** — **таблица** `container` (JPA: `MonitoredService`). Реквизиты **только** **`id`**, **`product_id`**, **`code`**, **`name`**. Есть FK **на** `product`. **Нет** FK **на** `environment`, `product_environment`. **Идентификация** в разрезе продукта/контура — **транзитивно** (`okd_pod` → `okd` → `product_environment` и т.д.; см. §3.1). **Цель** для `container_collect_config` — `container_id`; для строк `metrics` — `collect_target` с тем же контейнером (`okd_container` / `docker`).
- **Каталог метрики** — **таблица** `metric_catalog`.

#### 3.6.1 Соответствие терминов API, Java и таблиц БД

| Термин / объект в API | Таблица(ы) PostgreSQL | Примечание |
|--------|------------------------|------------|
| Application, продукт | `product` | |
| ContourType, «контур» | `environment` | |
| product_environment (legacy: app_environment) | `product_environment` | Один ряд на пару (продукт, контур); Keycloak-поля |
| `okd` (namespace в JSON) | `okd` | FK `product_environment_id` → `product_environment` (1:0..1) |
| `okd.pods[]` (в JSON) | `okd_pod` + `container` | Только `okd_pod` → `okd`, `okd_pod` → **`container`**; со **стороны** `container` к `okd_pod` **нет** ссылки |
| `virtual_machine`[] (в JSON) | `virtual_machine` | FK `product_environment_id` → `product_environment` (1:N) |
| `okd_namespace`, `vm_namespace` (в JSON, устар. псевдонимы) | *проекция* | Сериализация из `okd` / `virtual_machine`, **не** колонки `product_environment` |
| `keycloak_realm` | `product_environment` | |
| `MonitoredService` (JPA) | `container` | Только поля: **`id`**, **`code`**, **`name`** |
| Сбор Prometheus (OKD/VM/Docker) | `collect_target` + `metrics` + конфиги (`*_collect_config`) + `metric_catalog` | `metrics` → `collect_target` (контейнер / ВМ / OKD по `infra_type`) |
| Keycloak: метрики продукт+контур | `product_env_metric_config` | Без `container_id` → `app_metrics` |

#### 3.6.2 Схема взаимоотношений (реляционная, как в БД)

**OKD** (namespace) и **виртуальные машины** **нормализованы:** таблицы `okd` и `virtual_machine` ссылаются на **`product_environment`**. **Поды** (привязка контейнера к OKD) — **`okd_pod`**: **исходящие** FK только из **`okd_pod`** (на `okd` и на `container`); **с `container` стороны** к `okd_pod` связей **нет**. **Контейнер** — **`container`**: есть **`product_id`**, **нет** ссылок на **`environment`** / **`product_environment`**. Полные связи с `metric_*` — в §8.

```mermaid
erDiagram
  product ||--o{ product_environment : "product_id"
  environment ||--o{ product_environment : "environment_id"
  product_environment ||--o| okd : "product_environment_id"
  product_environment ||--o{ virtual_machine : "product_environment_id"
  okd ||--o{ okd_pod : "okd_id"
  okd_pod }|--|| container : "container_id"
  product {
    int id PK
    varchar code UK
  }
  environment {
    int id PK
    varchar code UK
  }
  product_environment {
    int id PK
    int product_id FK
    int environment_id FK
    text keycloak_realm
  }
  okd {
    int id PK
    int product_environment_id FK UK
    varchar namespace
  }
  virtual_machine {
    int id PK
    int product_environment_id FK
    varchar host_name
    varchar ip
  }
  okd_pod {
    int id PK
    int okd_id FK
    int container_id FK
  }
  container {
    int id PK
    int product_id FK
    varchar code
    varchar name
  }
```

**Потоки подстановок (§3.1):** для OKD-контекста `product_environment` **находят** по цепочке **`okd_pod` → `okd` → `product_environment`** (по `okd_pod.container_id` = выбранный `container`); **namespace** — из `okd`, **список ВМ** — из `virtual_machine` **той же** `product_environment`. **Тип** инфраструктуры сценария — в **`metric_catalog`** / связке `container_collect_config`, **не** в `container`. **Цель** сбора — **`container_id`**; у **`container`** только **`id`**, **`product_id`**, **`code`**, **`name`**.

#### 3.6.3 Взаимодействие метрик и объектов (что по чему собираем)

Система хранит **конфигурации метрик 4 типов**. Тип определяет:
1) **с каким объектом** конфигурация связана (что “измеряем”),  
2) **какой источник** опрашиваем и каким сборщиком,  
3) набор доступных **переменных шаблона** запроса.

**Типы конфигураций метрик и их привязка (согласовано с таблицами):**

- **OKD / VM / Docker (Prometheus)** — конфиги: **`container_collect_config`** / **`virtual_machine_collect_config`** / **`okd_collect_config`**; факт-значения — в **`metrics`** через **`collect_target_id`** (`collect_target` с нужной ссылкой и `infra_type`). **Namespace** в шаблоне: для пути **`okd_pod` → `okd`** — из **`okd.namespace`**, `product_environment` — из `okd.product_environment` (см. §3.1). У **`container` нет** полей продукта/контура. Связь **учёта** «под/лимит ↔ контейнер» **может** храниться в **`okd_pod`**; **временной ряд** в `metrics` идёт через **`collect_target.container_id`** (или `okd_id` / `virtual_machine_id`), **не** через `okd_pod`. Выражения PromQL в каталоге **дополняют** модель.
- **VM** — **цель** сбора в **`metrics`** — строка **`collect_target`** с **`virtual_machine_id`** и **`infra_type='vm'`**; конфиги — **`virtual_machine_collect_config`**. Каталог: **`metric_catalog.infra_type='vm'`**. **Инвентарный** перечень — **`virtual_machine`**. Сервис мониторинга (`container`) для VM-ветки не обязателен; PromQL фильтрует по `instance="{hostname}:{node-exporter-port}"` (порт из `NODE_EXPORTER_PORT`).
- **Метрики уровня namespace (квоты и т.д.)** — **`metric_catalog.infra_type='okd'`**, цель **`collect_target`** с **`okd_id`**; конфиги — **`okd_collect_config`**. Отдельной таблицы «только namespace без OKD» **нет**.
- **Keycloak** — `product_env_metric_config` (связь `product_environment` ↔ `metric_catalog`), пишет в `app_metrics`, **без** `container_id`.

**Связь конфигурации метрики с запросом к источнику:**

- Для каждого типа конфигурации существует **шаблон запроса по умолчанию** (на уровне каталога метрик/типа).
- Для конкретного объекта связь “конфигурация ↔ объект” может **переопределять** запрос (изменённый `request_data` / template).

Иерархия выбора шаблона:

- **Переопределение на связи “конфиг ↔ объект”** (если задано)  
  → **шаблон по умолчанию для типа конфигурации**.

```mermaid
flowchart TB
  PEC[product_environment<br/>realm]
  OKD[okd: namespace]
  VM[virtual_machine: host, ip]
  OKDPOD[okd_pod: limits, FK container]
  SVC[container: id, code, name]

  PEC --> OKD
  PEC --> VM
  OKD --> OKDPOD
  OKDPOD -->|только okd_pod → container| SVC
  PEC -->|контекст realm| TPL[Шаблоны PromQL / Keycloak]
  OKD -->|namespace| TPL
  SVC -->|container_collect_config| MCC[container_collect_config]
  MCC --> TPL

  TPL --> PROM[Prometheus collector]
  TPL --> KC[Keycloak collector]

  PROM --> METR[(metrics: collect_target_id, metric_id)]
  KC --> AM[(app_metrics: product+contour+metric)]

```

_На схеме **нет** сущностей `pod` / отдельной `virtual_machine` в БД: они **не** фигурируют в `erDiagram` §8. **Актуальный путь Prometheus → `metrics`:** `POST /metric/load` → **`MetricLoadService`** (слияние шаблонов, `query_range`, **`PrometheusResponseParser`**, upsert в `metrics`)._

**Требования к конфигурации сбора:**

- Для каждой пары «метрика–контейнер» существует возможность включить или выключить сбор (`enabled` в `container_collect_config`); выключенная метрика **исключается** из формул рекомендаций для данного контейнера.
- Индивидуальный шаблон (`request_data`) при сохранении должен быть **валидным JSON**; при сбросе система возвращается к `default_request_template` из каталога.
- Для Keycloak-метрик на уровне продукта/контура: при появлении новой строки в каталоге с `infra_type='keycloak'` система создаёт соответствующие строки `product_env_metric_config` для всех существующих `product_environment` с `enabled=false`, чтобы администратор явно включил сбор.

**Требования к правилам рекомендаций:**

- Правило имеет **приоритет** `priority` (целое число): **меньше — важнее**; определяет порядок проверки правил при выборке из БД и вклад в **`load_score`** при нескольких одновременно сработавших правилах (см. §3.4). Несколько правил могут сработать для одного сервиса одновременно — это не ошибка конфигурации, если так задумано.
- Правило может быть отключено (`enabled`) без удаления из БД.
- Формула ссылается на **коды метрик** каталога; недоступные или отключённые метрики приводят к пропуску правила для сервиса (см. §3.4).

### 3.7 Сбор метрик, расписание, журнал и обработка сбоев

**Режимы запуска сбора:**

| Режим | Триггер | Требование |
|---|---|---|
| Плановый | Cron-хоста или Kubernetes CronJob | Запуск раздельно по типу коллектора (`prometheus`, `keycloak`, `docker`) в соответствии с эксплуатационным регламентом |
| Ручной (UI) — **текущий Java-бэкенд** | Кнопка «загрузить метрику» / интеграция | **`POST /metric/load`** — одна метрика Prometheus за заданный интервал (`from_ts`…`to_ts`); см. Swagger **`/swagger-ui.html`**, OpenAPI **`/v3/api-docs`**. |
| Ручной (UI) — плановый сценарий (устар. API) | `POST /collector/run` | В актуальной сборке возвращает **HTTP 501** с текстом «используйте внешний планировщик»; полноценный синхронный прогон коллекторов **не** реализован в этом репозитории. |
| Ручной (CLI) — исторический Python-порт | `run_collector.py` | Если сохранён в смежном репозитории: те же семантические параметры; источник в журнале — `cli` |

**Календарь сбора (требование к данным):** в выборку попадают только **завершённые** календарные дни относительно даты запуска коллектора: «вчера» и ранее, в количестве до `days`; текущие сутки в срез **не включаются**. Граница «дня» при группировке точек и событий — **локальное время ОС** процесса коллектора (см. §5.2.3).

**Журнал запусков (`collector_run_log`):** для каждого запуска фиксируются тип коллектора, источник (`api` / `cli`), число дней, нормализованная область (продукт/контур/сервис), диапазон дат сбора, статус завершения, счётчики записей в `metrics` и `app_metrics`, время начала и окончания, текст ошибки при неуспехе. Пользователь UI может просмотреть историю с настраиваемым лимитом строк (см. §7.6).

**Поведение при ошибках источника:**

- Недоступность Prometheus или Keycloak, ошибка авторизации, ошибка парсинга шаблона — должны отражаться в логах и в записи журнала запуска; частично собранные данные не должны **тихо** подменяться нулями без отражения статуса прогона.
- Для вставок с конфликтом по ключу: для **`POST /metric/load`** в `metrics` используется **`ON CONFLICT DO UPDATE`** (идемпотентная перезапись значения для той же тройки `ts`, `collect_target_id`, `metric_id`); для `app_metrics` при повторном прогоне исторического коллектора значения по конфликтующему ключу могли **суммироваться** — при смешении стеков уточняйте фактическое поведение по коду записи.

---

## 4. Нефункциональные требования

| Параметр | Значение |
|---|---|
| Хранение данных | 2 года |
| Периодичность сбора | Ежедневно (cron/CronJob) |
| REST API | **Spring Boot 3.3** (Spring Web MVC), OpenAPI 3 — **springdoc** (`/swagger-ui.html`, `/v3/api-docs`) |
| База данных | PostgreSQL 15.7 |
| ORM | **Spring Data JPA** / Hibernate |
| Валидация / JSON | Jakarta Validation, Jackson (`SNAKE_CASE` для API) |
| Фронтенд | Alpine.js 3 + Chart.js 4 (SPA на чистом HTML/JS, раздаётся nginx) |
| Графики | Chart.js 4 |
| Экспорт | SheetJS (xlsx) 0.18.5 |
| Логирование | Централизованный logger, все этапы работы |
| Обработка ошибок | JSON-ответы с полем `detail/type`, HTTP 4xx/500 |
| Развёртывание | Docker Compose (dev) / OKD (Kubernetes CronJob для коллектора) |

---

## 5. Архитектура системы

**Схемы в этом документе:** обзорная архитектура — ASCII-блок ниже; связи объектов инфраструктуры с конфигами метрик и таблицами — mermaid в **§5.1** (подраздел сразу после заголовка «Компоненты»); сводный поток данных для Prometheus/Java — mermaid в **§5.2.5**. Отдельные файлы `.drawio` в репозитории **не** ведутся: каноничны текст спецификации и встроенные здесь диаграммы.

```
┌────────────────────────────────────────────────────────────────┐
│                      Внешние источники                        │
│   Prometheus  │  Keycloak REST API  │  Docker API / cAdvisor  │
└───────┬───────┴──────────┬──────────┴───────────┬─────────────┘
        │                  │                       │
        ▼                  ▼                       ▼
┌───────────────────────────────────────────────────────────────┐
│            Spring: MetricLoadService / Keycloak* / пробы      │
│   Prometheus: query_range + response_parse → metrics          │
│   Keycloak*: пивот и сводка (KeycloakAnalyticsService)        │
│   handler_type в каталоге: prometheus | keycloak | docker     │
└──────────────────────────┬────────────────────────────────────┘
                           │
                           ▼
┌───────────────────────────────────────────────────────────────┐
│                       Aggregator                              │
│   Агрегирует по политике метрики: max / min / avg / last      │
└──────────────────────────┬────────────────────────────────────┘
                           │
                           ▼
┌───────────────────────────────────────────────────────────────┐
│                Repository (слой работы с БД)                  │
│     bulk_insert агрегированных значений в таблицу metrics     │
│     Keycloak (агрегат + детализация) → app_metrics            │
└──────────────────────────┬────────────────────────────────────┘
                           │
              ┌────────────┴───────────┐
              ▼                        ▼
┌─────────────────────┐    ┌──────────────────────────────────────┐
│     REST API         │    │     Alpine.js SPA (nginx)            │
│     (Spring Boot)    │    │     Дашборды, графики, таблицы       │
│     CRUD + фильтры   │    │     Рекомендации по ресурсам         │
│     POST /analyze    │    │     Активность Keycloak (пивот)      │
│     POST /metric/load│    │     Параметры сбора, журнал          │
│     /swagger-ui*     │    │                                      │
│     /keycloak/*      │    │                                      │
└─────────────────────┘    └──────────────────────────────────────┘
              ▲
              │
┌─────────────────────┐
│     Job Runner       │
│  (cron / CronJob)    │
│  Запуск по расп.     │
└─────────────────────┘
```

### 5.1 Компоненты системы

#### Связи объектов инфраструктуры и конфигов метрик

Ниже — сжатая схема: к каким сущностям привязаны типы конфигов, откуда берутся шаблоны запросов и куда уходит результат сбора. Подробности полей и API — в §3.1, §8–§9 и таблицах раздела 8.

```mermaid
flowchart TB
  subgraph dom["Объекты (БД)"]
    PE["product_environment"]
    OKD["okd"]
    VM["virtual_machine"]
    POD["okd_pod"]
    MS["MonitoredService (container)"]
  end
  PE --> OKD
  PE --> VM
  OKD --> POD
  POD --> MS
  subgraph cfg["Конфиги метрик"]
    PEMC["product_env_metric_config\nKeycloak → product_environment"]
    OKDC["okd_collect_config\n→ okd"]
    VMC["virtual_machine_collect_config\n→ virtual_machine"]
    CCC["container_collect_config\nOKD-контейнеры → container"]
  end
  PE --> PEMC
  OKD --> OKDC
  VM --> VMC
  MS --> CCC
  subgraph tmpl["Шаблоны"]
    DEF["metric_catalog\nшаблоны по handler_type"]
    OVR["request_data на связке\n(опционально переопределяет)"]
  end
  DEF --> PEMC
  DEF --> OKDC
  DEF --> VMC
  DEF --> CCC
  OVR -.-> PEMC
  OVR -.-> OKDC
  OVR -.-> VMC
  OVR -.-> CCC
  subgraph run["Сбор и хранение"]
    MLS["POST /metric/load\nMetricLoadService"]
    KA["KeycloakAnalyticsService\nGET /keycloak/*"]
  end
  CCC --> MLS
  VMC --> MLS
  OKDC --> MLS
  PEMC --> KA
  MLS --> MTAB["таблица metrics"]
  KA --> ATAB["таблица app_metrics"]
```

**UI (конфигурация):** продукт → контур → { OKD | ВМ }; ограничения: нельзя создать OKD без контура; сервис нельзя привязать к OKD/ВМ, если в контуре нет соответствующего объекта (см. код и UX-тексты в UI).

#### Handler (Сборщик метрик)
- Выполняет опрос метрик через различные источники (Prometheus, Keycloak REST API, Docker API)
- Определяет способ опроса по полю `handler_type` из конфига
- Передаёт сырые данные в Aggregator

#### Подстановка шаблонов (Java)
- **`MetricLoadService`**: для **`POST /metric/load`** — **`JsonMerge.deepMerge`** каталога и `*_collect_config`, затем **`JsonMerge.replaceInJsonStrings`** с картой из **`buildTemplateVars`** (`{container}`, `{namespace}`, `{hostname}`, `{node-exporter-port}`, …).
- Значения: из `container` — **`code`** / **`name`**; namespace и IP — из **`okd`** / **`virtual_machine`** по `collect_target` (см. §3.1).
- В UI — **`InfraMapping`** и связанные сервисы для предпросмотра подстановок.

#### Aggregator
- Агрегирует сырые значения по политике метрики (`aggregation`: max, avg, min, last)
- Для рядов Prometheus коллектор вызывает единый метод свёртки точек за сутки по политике из каталога; для правил рекомендаций агрегирование за интервал выполняется в SQL (`RecommendationRuleRepo.get_aggregated_metrics`) по тому же набору политик

#### Repository (слой БД)
- Отвечает за сохранение, выборку и обновление данных
- Реализует CRUD и `bulk_insert` через универсальный `process_request`
- Все транзакции к БД только через репозиторий
- `ProductEnvMetricConfigRepo` управляет настройками Keycloak-метрик для продуктов и сохраняет результаты в `app_metrics`

#### Job Runner (планировщик)
- Запускает задачи сбора метрик по расписанию (cron / Kubernetes CronJob)

#### REST API (Spring Boot)
- CRUD для продуктов, контуров, **`product_environment`**, сервисов (**`/service`** = `container`), OKD, ВМ, каталога, конфигов, правил — REST-классы в пакете **`controller/`** (см. **§9.0**)
- **`POST /analyze`** — рекомендации по формулам (**`AnalysisService`**, **`FormulaEvaluator`**)
- **`POST /metric/load`** — загрузка одной Prometheus-метрики за интервал (**`MetricLoadService`**)
- **`GET /swagger-ui.html`**, **`GET /v3/api-docs`** — интерактивная документация OpenAPI (**springdoc**)
- **`GET /collector/runs`** — журнал (чтение из БД)
- **`POST /collector/run`** — **501 Not Implemented** (внешний планировщик или отдельный сервис сбора)
- **`GET /keycloak/user-activity`**, **`/keycloak/users-summary`** — пивот и сводка (**`KeycloakAnalyticsService`**)
- Ошибки: **`GlobalExceptionHandler`** → JSON с полем **`detail`**, HTTP 4xx/5xx

#### Alpine.js SPA (UI)
- Веб-интерфейс — одностраничное приложение на Alpine.js + Chart.js
- Раздаётся через nginx; в dev-стеке `index.html`, `app.js`, `app.css` могут монтироваться томом из репозитория (см. раздел 12)
- Hash-based роутинг (`#/dashboard`, `#/services`, `#/container-detail/:id`, `#/collectors`, и т.д.)
- Состоит из 7 страниц (описание в разделе 7)

#### Formula Engine (`FormulaEvaluator`)
- Безопасный AST-вычислитель математических и логических выражений (**`com.infraadvisor.service.FormulaEvaluator`**)
- Принимает строку формулы и словарь значений метрик
- Поддерживает: арифметику, сравнения, `AND`/`OR`/`NOT`

### 5.2 Сбор и запись метрик: актуальная реализация (Java)

Репозиторий **`InfraAdvisor`**: бэкенд на **Spring Boot 3.3** (модуль **`infra-advisor-backend`**). Каталог Python-коллекторов (`app/collectors/`, `run_collector.py`) **не** является частью этой кодовой базы; при необходимости ежесуточного массового сбора его роль выполняет **внешний планировщик** (CronJob, Airflow и т.п.), вызывающий **`POST /metric/load`** по каждой паре «метрика × `collect_target`» или отдельный сервис.

#### 5.2.1 Prometheus → таблица `metrics`

| Компонент | Пакет / класс | Назначение |
|---|---|---|
| Загрузка одной метрики | `MetricLoadService` | Валидация запроса, merge **`metric_catalog.default_request_template`** и **`*_collect_config.request_data`**, подстановка плейсхолдеров, вызов range API |
| HTTP к Prometheus | `PrometheusRangeQueryClient` | `GET …/api/v1/query_range` (`PROM_URL` из `application.yml` / `AppProperties`) |
| Разбор ответа | `PrometheusResponseParser` | Поле **`response_parse`** в шаблоне: `format`, `result_kind`, `series` (`label_match` \| `all`), `per_timestamp_reduce` |
| Слияние JSON | `JsonMerge` | `deepMerge`, `replaceInJsonStrings` |
| Запись | `JdbcTemplate` | `INSERT … ON CONFLICT DO UPDATE` в **`metrics`** |

Точка входа API: **`POST /metric/load`** (и вариант с завершающим `/`); контракт тела — в OpenAPI (**Swagger UI**).

#### 5.2.2 Keycloak и `app_metrics`

Чтение активности для UI (**`GET /keycloak/user-activity`**, **`/keycloak/users-summary`**) реализовано в **`KeycloakAnalyticsService`** (токен, запросы к Admin API, агрегирование в памяти по данным из Keycloak и/или БД — см. код). Массовая фоновая запись **`app_metrics`** «как в старом KeycloakCollector» в этом репозитории может быть неполной; уточняйте по фактическим сервисам деплоя.

#### 5.2.3 Пробы и вспомогательные сценарии

| Эндпоинт / сервис | Назначение |
|---|---|
| `CollectorProbeService` | `GET /collector/test-ui`, **`POST /collector/test-request`** — проверка запросов к источникам |
| `MetricProbeReportService` | `GET /report/metric-probe` — отчёт по пробам |
| `POST /collector/run` | **501** — заглушка; сообщение клиенту: использовать внешний планировщик |

#### 5.2.4 Историческая реализация (Python, справочно)

В прошлой постановке ежесуточный сбор выполняли модули **`app/collectors/`** (`PrometheusCollector`, `KeycloakCollector`, `DockerCollector`-заглушка), точка входа **`run_collector.py`** / **`POST /collector/run`**. Алгоритмы календаря сбора, почасовой разбивки Keycloak и роли **`Aggregator`** сохраняют методологический смысл (§3.2, §6 шаги 3–4), но **код** на Python в данный репозиторий не переносился.

#### 5.2.5 Сводная схема потоков данных

Основной рабочий путь для инфраструктурных метрик: внешний планировщик (CronJob, Airflow и т.п.) вызывает **`POST /metric/load`**; **`MetricLoadService`** ходит в Prometheus **`query_range`**, разбирает ответ (**`PrometheusResponseParser`** / **`response_parse`**), пишет в **`metrics`**. Параллельно для Keycloak в UI используется **`KeycloakAnalyticsService`** (чтение Admin API, пивот; при необходимости запись в **`app_metrics`** — см. §5.2.2). **`POST /collector/run`** в этом репозитории — **501** (точка расширения под внешний оркестратор).

```mermaid
flowchart TB
  SCH["Внешний планировщик\n(CronJob / Airflow / …)"]
  SCH -->|"POST /metric/load"| MLS["MetricLoadService"]
  PR["Prometheus\nquery_range"] --> MLS
  MLS --> M["Таблица metrics\n(ON CONFLICT DO UPDATE)"]
  KCAPI["Keycloak Admin API"] --> KA["KeycloakAnalyticsService\nGET /keycloak/*"]
  KA --> AM["Таблица app_metrics\n(по факту реализации)"]
  CL["Клиент POST /collector/run"] -.->|"501 Not Implemented"| STUB["Заглушка"]
```

---

## 6. Бизнес-процесс

Ниже описан сквозной сценарий от пустой конфигурации до регулярного использования аналитикой. Шаги могут частично перекрываться по времени (например, расширение каталога метрик после ввода эксплуатации), но **логический порядок** сохраняется: без мастер-данных и конфигурации смысленный сбор невозможен.

### Шаг 1 — Конфигурирование

**Цель шага:** подготовить систему так, чтобы для каждого измеряемого объекта (сервиса или пары продукт–контур для Keycloak) были известны источник данных, шаблон запроса и политика агрегации.

**Действия через API или UI:**

- Продукты (проекты) — иерархия в UI; у **`container`** есть **`product_id`**, **нет** `environment_id` / `product_environment_id`
- Контуры (environments) — справочник; привязка к контуру **не** в строке `container` (см. §3.6, §8)
- Окружение приложения (**`product_environment`**) — `keycloak_realm`; **OKD/ВМ** — в дочерних таблицах `okd`, `virtual_machine`, `okd_pod` (см. §8); в API — **`/okd`**, **`/virtual-machine`**, **`/okd-pod`**, **`/service`** (см. §9); опционально псевдонимы `okd_namespace` / `vm_namespace` в JSON для UI
- Контейнеры: в БД **только** `id` / `code` / `name`; тип сценария (OKD / VM / Docker) — по **`metric_catalog`** / конфигам сбора, **не** по полю в `container`. Keycloak-метрики **без** контейнера в `container`
- Метрики и параметры их сбора (каталог метрик с политикой агрегации и `handler_type`)
- **Keycloak-метрики** (`infra_type='keycloak'`) настраиваются в разделе «Конфигурация → Продукты» для каждого продукта/контура через `product_env_metric_config`; при добавлении новой Keycloak-метрики в каталог она автоматически появляется (неактивной) во всех продуктах
- Правила формирования рекомендаций (формулы с кодами метрик)

**Критерии готовности шага:**

- Для каждого контейнера, по которому ожидаются рекомендации, созданы записи в `container_collect_config` (в т.ч. по умолчанию из каталога) и включены нужные метрики.
- Для продуктов с Keycloak заданы корректные `keycloak_realm` и при необходимости URL; включены нужные строки `product_env_metric_config`.
- Набор правил покрывает ожидаемые сценарии (CPU/RAM/disk/security/Keycloak) с осмысленными приоритетами; тестовый прогон формул возможен через `POST /analyze` после появления данных.

**Типичные ошибки на шаге:** несогласованный `namespace` и реальный кластер; не задан host/ip в **`virtual_machine`** или неверный `NODE_EXPORTER_PORT` (в итоге `instance` не совпадает); опечатка в коде метрики в формуле; отключённая метрика, входящая в единственное правило.

### Шаг 2 — Запуск фоновой задачи

**Цель шага:** регулярно инициировать сбор без участия пользователя.

Job Runner по расписанию определяет список активных задач и запускает коллектор. В эксплуатации обычно настраиваются **отдельные** расписания или CronJob для Prometheus- и Keycloak-коллекторов, чтобы изолировать длительность и сбои одного источника от другого.

**Критерии готовности шага:** в окружении заданы переменные доступа к Prometheus и Keycloak (см. настройки приложения и коллектора); учётная запись Keycloak имеет права на чтение событий в нужных realm.

### Шаг 3 — Сбор «сырых» данных

**Цель шага:** получить из внешних систем достаточный объём данных для последующей свёртки в одно значение на метрику на дату (или набор значений для Keycloak с разбивкой по пользователям).

**Для метрик сервисов (OKD, VM, Docker) в Java-репозитории:** **`POST /metric/load`** + **`MetricLoadService`**

- Использует включённые строки **`container_collect_config`** / **`virtual_machine_collect_config`** / **`okd_collect_config`** (merge с каталогом)
- Подстановка плейсхолдеров — **`JsonMerge.replaceInJsonStrings`** + **`buildTemplateVars`** (см. §3.1)
- Обращение к Prometheus **`query_range`**, разбор — **`PrometheusResponseParser`**, запись — **`metrics`**

**Для Keycloak в UI:** **`KeycloakAnalyticsService`** — чтение событий и построение пивота / сводки (**`/keycloak/*`**).

**Дополнительно:** массовый PromQL → **`app_metrics`** как в старой ветке Python-коллектора в этой кодовой базе **может не дублироваться** — проверяйте фактические сервисы. **`handler_type=docker`**: заглушка на уровне доменной модели; **`POST /collector/run`** возвращает **501**.

**Критерии успешного шага:** для **`POST /metric/load`** — HTTP 200 от Prometheus и непустой или ожидаемо пустой набор точек после `response_parse`; при фоновом коллекторе (если используется) — запись в **`collector_run_log`**.

### Шаг 4 — Агрегация

**Цель шага:** привести данные к одному числу на метрику на интервал анализа в соответствии с каталогом.

Для **`POST /metric/load`:** на этапе запроса к Prometheus несколько рядов на один timestamp сворачиваются по **`response_parse.per_timestamp_reduce`**. Для **`POST /analyze`** и графиков: агрегация по политике **`aggregation`** метрики выполняется в **`AnalysisService`** / SQL при выборке ряда из **`metrics`**. Для Keycloak в классической постановке почасовая разбивка и политика каталога применялись в Python-коллекторе; в Java-ветке пивот строится из событий/API — см. **`KeycloakAnalyticsService`**.

**Требование согласованности:** политика **`aggregation`** должна одинаково интерпретироваться в **`POST /analyze`** и при отображении нескольких точек на одну дату в UI.

### Шаг 5 — Сохранение

**Цель шага:** обеспечить последующие запросы аналитики идемпотентным и предсказуемым способом.

Слой данных:

- Метрики Prometheus → **`MetricLoadService`** / JPA-репозитории → таблица **`metrics`** (`ts, collect_target_id, metric_id, value`) и **`collect_target`**
- Keycloak-метрики → таблица **`app_metrics`** (запись массовым коллектором может быть вынесена из этого репозитория)

**Постусловия:** данные доступны через REST API и SPA; повторный **`POST /metric/load`** с теми же ключами **перезаписывает** значения (**`ON CONFLICT DO UPDATE`**); для **`app_metrics`** при внешних сценариях возможно иное поведение на конфликте (см. §3.7).

### Шаг 6 — Представление данных

**Цель шага:** дать пользователю ответы на вопросы «как было потребление», «что рекомендует система» и «кто был активен в Keycloak».

- Alpine.js SPA строит графики и таблицы по агрегированным данным
- `POST /analyze` вычисляет рекомендации: для каждого правила выбирает значения метрик с применением политики агрегации, проверяет отключённые метрики, вычисляет формулу

**Сценарии использования на шаге:**

| Сценарий | Действия пользователя | Результат |
|---|---|---|
| Оперативный обзор | Открыть дашборд, выставить фильтры и период | Таблица сервисов со статусами рекомендаций |
| Разбор сервиса | Перейти в детализацию сервиса | Графики и таблица метрик за период, блок сработавших правил |
| Аудит Keycloak | Открыть раздел «Активность», выбрать метрику и период | Пивот и сводка; при необходимости выгрузка в Excel |
| Повтор сбора после инцидента | Вызвать **`POST /metric/load`** (или внешний планировщик по расписанию) для нужных метрики и цели | Upsert в **`metrics`**; при необходимости — запись в **`collector_run_log`** внешним процессом |

---

## 7. Веб-интерфейс (Alpine.js SPA)

### 7.1 Общий дашборд (`#/dashboard`)

**Назначение:** Быстрый обзор состояния системы одним экраном.

**Содержимое:**
- Фильтры: Продукт, Контур, Тип инфраструктуры, диапазон дат (влияют на все данные дашборда)
- Summary-карточки: количество продуктов, сервисов, метрик за сегодня, активных конфигов
- Таблица сервисов с рекомендациями (цветные статусы)
- Переход к детализации сервиса по клику

---

### 7.2 Список сервисов (`#/services`)

**Назначение:** Сводная таблица состояния всех сервисов с рекомендациями.

**Содержимое:**
- Фильтры: Продукт, Контур, тип инфраструктуры (по **каталогу**/контексту, **не** поле `container`)
- Таблица: Продукт, Контур, **Код**, **Имя** (`container.name`), тип (из контекста/каталога), статус рекомендации, действия
- Цветные иконки статусов
- Кнопка перехода на детализацию сервиса (передаёт текущий диапазон дат)

---

### 7.3 Детализация контейнера (`#/container-detail/:id`)

**Назначение:** Детальный анализ метрик конкретного сервиса за период.

**Содержимое:**
- Заголовок: **код** и **имя** из `container`; продукт, контур, тип инфраструктуры — из **контекста** (JOIN / каталог), **не** из дополнительных полей `container`
- Фильтры: диапазон дат (передаётся при переходе с дашборда / списка сервисов)
- Line-chart: временные ряды метрик за период (Chart.js)
- Таблица: дата / метрика / значение / единица измерения
- Блок рекомендаций, вычисленных по формулам за выбранный период

---

### 7.4 Активность (`#/keycloak`)

**Назначение:** Анализ активности пользователей через Keycloak по продуктам, контурам и логинам.

**Фильтры:**
| Фильтр | Описание | Обязательный |
|---|---|---|
| Контур | Выбор окружения; по умолчанию — Продуктивный (`prod`) | Да |
| С / По | Диапазон дат | Да |
| Метрика | login / logout / error | Да |
| Пользователь | Конкретный логин или «Все» | Нет |
| Продукт | Фильтрация строк таблиц | Нет |
| URL | Фильтрация строк таблиц | Нет |
| По каждому пользователю | Флаг разбивки пивота по логинам | Нет |

**Таблица 1 — Активность по дням (пивот):**
- Строки = (Продукт, URL) — обычный режим
- Строки = (Продукт, URL, Логин) — при включённом флаге «По каждому пользователю»
- Столбцы = даты выбранного периода (формат ДД.ММ)
- Значение без разбивки = количество уникальных пользователей с ненулевой метрикой за день
- Значение с разбивкой или при выборе конкретного пользователя = 1 (активен) / 0 (нет активности)
- Цветовая легенда: зелёный ≥10, жёлтый 5–9, синий 1–4 (в режиме счётчика); зелёный = активен (в режиме 1/0)
- Горизонтальная прокрутка при большом числе дат (sticky-заголовки)

**Таблица 2 — Пользователи с активностью за период:**
- Строки = (Продукт, URL)
- Колонка «Пользователи» — список логинов, имеющих ненулевую выбранную метрику хотя бы за один день периода, в виде цветных бейджей

**Кнопка «⬇ Excel»** (появляется при наличии данных):
- Выгружает обе таблицы в один `.xlsx`-файл с двумя листами:
  - Лист «Активность по дням»
  - Лист «Пользователи за период»
- Имя файла: `keycloak_<контур>_<метрика>_<с>_<по>.xlsx`

---

### 7.5 Параметры сбора метрик (`#/templates`)

**Назначение:** Просмотр и индивидуальная настройка параметров сбора (PromQL-запросов) для каждого сервиса.

**Фильтры:**
- Область (продукт/контур) и **контейнер** (каскад/выбор): контекст для шаблона **не** из полей `container` в БД, а из выбранной области + разрешения к `product_environment` / цепочке `okd`

**Таблица:**
| Колонка | Описание |
|---|---|
| Метрика | Название и код метрики |
| Запрос | JSON-шаблон с подставленными значениями переменных (серый = по умолчанию, синий = индивидуальный) |
| Источник | «По умолчанию» / «Свой» |
| Действия | Редактировать / Сбросить / Удалить |

**Отображение шаблона по умолчанию:**
- Для строк с шаблоном по умолчанию — **уже разрешённый запрос**; переменные из **`container`** — только `code` и `name` (§3.1), остальное — из **`product_environment`** и пр. согласно области

**Редактор запроса (inline):**
- Textarea с JSON
- Блок справки с текущими значениями переменных подстановки для выбранного сервиса:
  `{container}`, `{namespace}`, `{hostname}`, `{node-exporter-port}`
- Валидация JSON перед сохранением
- Сохранение создаёт/обновляет запись в `container_collect_config`
- Сброс возвращает к `default_request_template` из каталога метрики

---

### 7.6 Журнал запусков коллекторов (`#/collectors`)

**Назначение:** Ручной запуск сбора метрик и просмотр истории запусков (в т.ч. из CLI и API).

**Панель «Запуск сбора» (карточка):**
- Шапка: заголовок, краткое пояснение (календарные дни без «сегодня», возможная длительность запроса), бейдж-подсказка «Долгий запрос».
- Секция **«Параметры сбора»**: выбор коллектора (`prometheus` / `keycloak` / `docker`), поле **«Дней»** (1…366).
- Секция **«Область (необязательно)»**: каскадные фильтры **Продукт**, **Контур**, **Сервис** (пустые значения — без ограничения по соответствующему измерению).
- Кнопка **«Запустить сбор»**; на время выполнения блокируется (синхронный вызов API).

**Блок «История»:**
- Таблица последних запусков из `GET /collector/runs` (колонки: идентификатор, коллектор, источник триггера, дней, продукт/контур/сервис, срез дат, статус, счётчики, время).
- Выбор лимита строк (25 / 50 / 100) и кнопка обновления.

---

### 7.7 Конфигурация (`#/config`)

**Назначение:** Управление настройками системы без перекомпиляции кода.

#### 7.7.1 Базовый принцип интерфейса настройки: «Продукт → Контур → Инфраструктура (OKD/VM)»

Интерфейс настройки должен исключать создание **некорректных связей** за счёт работы пользователя
в контексте выбранных **продукта и контура**.

**Ключевая навигация (дерево):**

- **Продукт**
  - **Контур**
    - **OKD** (namespace) — *0..1 на пару продукт+контур*
      - **Сервисы в OKD** (привязки)
    - **VM** — *0..N виртуальных машин на пару продукт+контур*
      - **Сервисы на VM** (привязки)

**Важно про «несколько реплик сервиса»:**

- Реплики — это **атрибут наблюдения**, а не объект настройки.
- В UI для связки «Сервис в OKD» допускается показывать поле **Replicas: N** как read-only (если доступно из источника),
  но **не требуется** ручной выбор pod’ов/реплик для настройки связей.

#### 7.7.2 Правила целостности и блокировки действий в UI (guardrails)

UI обязан предотвращать операции, которые заведомо нарушают целостность связей:

- **Нельзя создать OKD** для:
  - несуществующего контура;
  - контура, помеченного как «выключен/неактивен» в конфигурации продукта (если такой флаг используется в UI).
- **Нельзя создать привязку сервиса к OKD**, если:
  - в выбранном контуре **не создан OKD** (namespace отсутствует).
- **Нельзя создать привязку сервиса к VM**, если:
  - в выбранном контуре **нет ни одной** записи VM.

Эти ограничения должны отражаться прямо в UI:

- контуры/действия недоступны (disabled) с объяснением причины;
- вместо ошибки после сохранения пользователь видит CTA «Сначала настройте OKD» / «Добавьте VM».

**Вкладки:**

**«Продукты»:**
- Форма добавления/редактирования (код, название, описание)
- Таблица с кнопкой раскрытия конфигурации по контурам (`▶`)
- Раскрытая панель для каждого контура:
  - Чекбокс «Активен»
  - Поля: OKD namespace, перечень ВМ (в API — `okd` / `virtual_machine` или псевдонимы `okd_namespace` / `vm_namespace`), Keycloak realm; в БД — строки `okd` / `virtual_machine` / `okd_pod`, а не текстовые колонки PEC
  - Кнопка «Сохранить» применяет изменения окружения (PEC и связанные `okd` / `virtual_machine` / `okd_pod`) для продукта
  - Секция **Keycloak-метрики**: таблица всех метрик с `infra_type='keycloak'` из каталога с чекбоксами «Включена» и кнопкой раскрытия шаблона запроса
    - **Режим чтения**: отображается шаблон с подставленным значением `{realm}`
    - **Режим редактирования**: textarea с сырым шаблоном (`{realm}` как плейсхолдер) и подсказкой с реальным значением realm
    - Новые Keycloak-метрики из каталога появляются автоматически (неактивными)

**«Сервисы»:**
- Форма: **Код** (уникальный), **Имя** — реквизиты согласно §8; **без** продукта/контур/типа инфра **в** строке `container`
- Фильтры: по **коду** / **имени**; по продукту/контуру — **косвенно** (JOIN с `okd_pod`/`okd`/`product_environment` и т.д.)
- Вкладка не используется для сущностей **только** Keycloak (метрики Keycloak — в «Продуктах»)
- Действия: редактировать, удалить

**«Инфраструктура» (рекомендуемая вкладка, вместо разрозненных связей):**

- Дерево **Продукт → Контур → OKD/VM** (см. §7.7.1).
- Внутри выбранного контура:
  - блок **OKD**:
    - создать/изменить/удалить namespace OKD;
    - список «Сервисы в OKD» (привязки);
    - отображение *read-only* числа реплик (если доступно).
  - блок **VM**:
    - CRUD списка VM (host/ip);
    - список «Сервисы на VM» (привязки).
  - все кнопки создания/привязки подчиняются guardrails (§7.7.2).

**«Каталог метрик»:**
- Форма: код, название, единица измерения, тип инфраструктуры, политика агрегации, обработчик (`handler_type`), описание
- Фильтры таблицы: по типу инфраструктуры, по подстроке кода метрики
- Раскрытая панель (`▶`): textarea для редактирования `default_request_template` (JSON) с валидацией
- Действия: редактировать, удалить

**«Правила рекомендаций»:**
- Форма: Название, Тип инфраструктуры, Формула, Результирующий статус, Описание, Приоритет, Активно
- Фильтры таблицы: по названию, типу инфраструктуры, по вхождению метрики в формулу
- Таблица колонок: Название, Инфра, Формула, Рекомендация, Приор., Вкл, Действия

**«Справочники»** (только чтение):
- Контуры (Код, Название)
- Типы обработчиков (prometheus, keycloak, docker)
- Политики агрегации (max, min, avg, last)
- Типы инфраструктуры: `okd` (namespace), `okd_container` (контейнеры OKD), `vm`, `docker` — `keycloak` скрыт, т.к. не используется при создании контейнеров

### 7.8 Модальные окна, подтверждения и уведомления (обязательные правила SPA)

**Цель:** единообразный UX, доступность с клавиатуры, отсутствие блокирующих нативных диалогов браузера в сценариях работы пользователя.

#### 7.8.1 Запрещено в коде UI (кроме отладки)

- Не вызывать **`window.confirm`**, **`window.alert`**, **`window.prompt`** для сценариев «спросить пользователя», «показать ошибку», «длинный текст» — эти вызовы блокируют вкладку, плохо сочетаются с e2e-тестами и со стилем приложения.

#### 7.8.2 Выбор типа диалога (канон для новых экранов)

| Ситуация | Реализация | Примечание |
|---|---|---|
| Вопрос **да/нет** (или OK/Отмена), **без полей ввода** | **`appConfirmAsk({ title, message, confirmLabel?, cancelLabel?, variant? })`** + глобальный блок **`#app-confirm-ui`** в `index.html` | `variant: 'danger'` — для разрушительных действий. Реализация: `confirm.js`, стор `Alpine.store('appConfirm')`. |
| **Форма** в модалке (даты, чекбоксы, текстовые поля, несколько кнопок с разной логикой) | Своя разметка **`.app-modal-backdrop`** + **`x-effect`** с **`$store.appModal.sync('уникальныйКлюч', открыт)`** | Один ключ на слой; при закрытии снимать lock, иначе останется затемнение страницы. См. `modal.js`. |
| **Длинный или многострочный** текст (ошибка импорта, трассировка, JSON) | **`appNotifyAlert(title, message)`** | Прокрутка внутри панели; стор `appNotify`. Реализация: `notify.js` + разметка alert-модалки в `index.html`. |
| **Короткое** сообщение без блокировки экрана | **`appToast(message, { variant?, durationMs? })`** | Варианты: `info` \| `success` \| `warn` \| `error`. |

Дублировать смысл «глобального confirm» отдельными одноразовыми `window.confirm` в `app.js` **нельзя** — расширять существующие сторы/шаблоны.

#### 7.8.3 Затемнение, закрытие по фону и блокировка кликов

- Глобальный признак «открыто модальное»: класс **`app-modal-open`** на `<html>` через **`appModal.sync`** (`modal.js`); в `app.css` по этому классу блокируются клики по основному `.layout`, пока открыт хотя бы один слой.
- Для модалок с затемнением, где уместно закрытие без сохранения: обрабатывать **`@mousedown.self`** на **backdrop** (клик по самому затемнению, не по панели), вызывая отмену/закрытие (как у глобального confirm, alert-модалки, модалок журнала сбора — по фактической разметке `index.html`).

#### 7.8.4 Фокус и доступность

- Перед открытием **`appConfirmAsk`** запоминается активный элемент; после **Подтвердить** / **Отмена** фокус **возвращается** на инициатора, если элемент ещё в DOM.
- При открытии подтверждения фокус переносится на **основную кнопку** действия (primary / warn) внутри диалога.
- Для модалок с формой — при открытии переводить фокус на первое осмысленное поле (дата запуска, поле ввода и т.д.) в **`$nextTick`**, согласованно с `x-effect` в разметке.
- Для alert-модалки уведомлений — при открытии фокус на кнопке **`Закрыть`** / primary в панели; при закрытии возврат фокуса на инициатора выполняется с небольшой отложенной очередью (`requestAnimationFrame`), чтобы не конфликтовать с обработкой клика по затемнению.
- **Ловушка фокуса (Tab):** внутри глобального **`appConfirm`** и alert **`appNotify`** на корне **`.app-modal-panel`** вызывается **`$store.appModal.trapTab($event, $el)`**, чтобы цикл Tab оставался внутри панели.

#### 7.8.5 Тосты

- Одновременно отображается **не более заданного лимита** всплывающих тостов (текущая реализация: **`maxToasts`** в `notify.js`; при переполнении удаляется самый старый). Новым экранам не поднимать лимит без причины.

#### 7.8.6 Проверка регрессий

- Сценарии с подтверждением деструктивных или массовых операций должны оставаться покрытыми **e2e** там, где возможно (например, отсутствие нативного `dialog` в Playwright при действии «Собрать все» и т.п.).

**Файлы реализации (статический UI):** `docker/ui/static/modal.js`, `confirm.js`, `notify.js`, фрагменты `index.html` с `#app-confirm-ui`, alert-модалкой и backdrop’ами страниц.

---

## 8. Схема базы данных

Ниже — **полный перечень** физических таблиц PostgreSQL, используемых приложением, с привязкой к классам домена. Детальные поля — в подразделах «Таблица `…`»; составной ключ `metrics` описан отдельно.

### Реестр таблиц и соответствие сущностям

| № | Таблица PostgreSQL | Класс(ы) JPA / домен | Примечание |
|---:|---|---|---|
| 1 | `product` | `Application` (канонично), `Product` *(deprecated, тот же `@Table`)* | Продукт / приложение |
| 2 | `environment` | `ContourType` (канонично), `EnvironmentEntity` *(deprecated, тот же `@Table`)* | Контур / тип контура |
| 3 | `product_environment` | `ProductEnvironment` | Конфиг «продукт+контур» (Keycloak, дочерние OKD/ВМ); FK `product_id`, `environment_id` |
| 4 | `okd` | `OkdEntity` | Namespace OKD; FK → `product_environment` (0..1 на строку PE) |
| 5 | `virtual_machine` | `VirtualMachineEntity` | Инвентарные ВМ контура; FK → `product_environment` |
| 6 | `okd_pod` | `OkdPodEntity` | FK на `okd` и на `container` (**только** эта таблица **ссылается** на `container` в OKD-учёте; **без** обратных ссылок/коллекций со `container`) |
| 7 | `container` | `MonitoredService` | **`id`**, **`product_id`**, **`code`**, **`name`**; FK на **`product`**; **без** FK на **`environment`** / **`product_environment`**; контур — транзитивно |
| 8 | `metric_catalog` | `MetricCatalog` | Каталог метрик |
| 9 | `container_collect_config` | `MetricCollectConfig` | Пара метрика–контейнер (`container_id`), шаблон сбора |
| 10 | `virtual_machine_collect_config` | *(JDBC / native SQL в сервисах)* | Пара метрика–ВМ |
| 11 | `okd_collect_config` | *(JDBC / native SQL в сервисах)* | Пара метрика–OKD |
| 12 | `collect_target` | `CollectTarget` | Цель сбора Prometheus |
| 13 | `metrics` | `MetricPoint` + `MetricPointId` *(составной PK)* | Временной ряд по `collect_target` |
| 14 | `product_env_metric_config` | `ProductEnvMetricConfig` | Keycloak-метрики на `product_environment` |
| 15 | `app_metrics` | *(SQL / JDBC / native)* | Keycloak: агрегаты и по пользователям; FK → `product_environment` |
| 16 | `collector_run_log` | `CollectorRunLog` | Журнал запусков коллекторов |
| 17 | `recommendation_rule` | `RecommendationRule` | Правила рекомендаций (формулы) |

**API (record / DTO):** типы `Okd`, `VirtualMachine`, `Pod` в JSON отражают таблицы `okd`, `virtual_machine`, `okd_pod`; псевдонимы `okd_namespace` / `vm_namespace` при необходимости **проецируют** нормализованные данные, а не обязательные колонки `product_environment`.

### Составной ключ таблицы `metrics`

Сущность `MetricPoint` использует вложенный ключ `MetricPointId`: поля **`ts`**, **`collect_target_id`**, **`metric_id`** образуют **составной первичный ключ**. Семантика «по какому контейнеру / ВМ / OKD» задаётся строкой **`collect_target`** (см. миграцию `V3__pods_collect_targets.sql`).

### 8.0 Связи таблиц (ER)

**Связи с `product_environment`:** на **`product_environment`** по FK ссылаются **конфигурационные** сущности (`okd`, `virtual_machine`, `product_env_metric_config`, `app_metrics`). **`container`** имеет FK **на** `product` (**`container.product_id`**) и реквизиты `id`, `code`, `name`; **не** имеет FK на `environment` / `product_environment`. **`okd_pod` → `container`:** на `container` **указывает** `okd_pod.container_id`. Таблица **`collect_target`** — цель сбора (`infra_type` + ровно одна из ссылок на `container` / `virtual_machine` / `okd`). Таблица `metrics` — `(ts, collect_target_id, metric_id)`. `collector_run_log` — опционально `product` / `product_environment` / `container` (см. подраздел). `recommendation_rule` — без FK в БД.

```mermaid
erDiagram
  product ||--o{ product_environment : "product_id"
  environment ||--o{ product_environment : "environment_id"
  product_environment ||--o| okd : "product_environment_id"
  product_environment ||--o{ virtual_machine : "product_environment_id"
  product_environment ||--o{ product_env_metric_config : "product_environment_id"
  product_environment ||--o{ app_metrics : "product_environment_id"
  okd ||--o{ okd_pod : "okd_id"
  okd_pod }|--|| container : "container_id"
  product ||--o{ container : "product_id"
  metric_catalog ||--o{ product_env_metric_config : "metric_id"
  metric_catalog ||--o{ container_collect_config : "metric_id"
  container ||--o{ container_collect_config : "container_id"
  infra_type ||--o{ collect_target : "infra_type"
  container ||--o{ collect_target : "container_id"
  okd ||--o{ collect_target : "okd_id"
  virtual_machine ||--o{ collect_target : "virtual_machine_id"
  collect_target ||--o{ metrics : "collect_target_id"
  metric_catalog ||--o{ metrics : "metric_id"
  product ||--o{ collector_run_log : "product_id (nullable)"
  product_environment ||--o{ collector_run_log : "product_environment_id (nullable)"
  container ||--o{ collector_run_log : "container_id (nullable)"
  product {
    int id PK
    varchar code UK
  }
  environment {
    int id PK
    varchar code UK
  }
  product_environment {
    int id PK
    int product_id FK
    int environment_id FK
  }
  okd {
    int id PK
    int product_environment_id FK
  }
  virtual_machine {
    int id PK
    int product_environment_id FK
  }
  okd_pod {
    int id PK
    int okd_id FK
    int container_id FK
  }
  container {
    int id PK
    int product_id FK
    string code
    string name
  }
  infra_type {
    string code PK
  }
  infra_type ||--o{ metric_catalog : "infra_type"
  metric_catalog {
    int id PK
  }
  product_env_metric_config {
    int id PK
    int product_environment_id FK
    int metric_id FK
  }
  container_collect_config {
    int id PK
    int metric_id FK
    int container_id FK
  }
  collect_target {
    int id PK
    string infra_type FK
    int container_id FK
    int virtual_machine_id FK
    int okd_id FK
  }
  metrics {
    timestamp ts
    int collect_target_id FK
    int metric_id FK
  }
  app_metrics {
    date activity_date
    int product_environment_id
    int metric_id
    string login
    string realm
    string url
  }
  collector_run_log {
    int id PK
  }
  recommendation_rule {
    int id PK
  }
```

Диаграмма **erDiagram** выше и таблицы ниже по каждой сущности — **единственный канон** для полей, типов и ограничений; отдельные внешние исходники диаграмм не используются.

### Таблица `product`

JPA: `Application` (основной класс сущности «продукт»).

| Поле | Тип | Описание |
|---|---|---|
| id | INTEGER PK | Идентификатор |
| code | VARCHAR UNIQUE | Уникальный код продукта |
| name | VARCHAR | Название продукта / проекта |
| description | TEXT | Описание |

### Таблица `environment`

JPA: `ContourType` (справочник контуров). Прямой FK **на** `environment` в учётных таблицах — у **`product_environment`**; у **`container`** нет ссылки на **`environment`** / **`product_environment`**, но есть **`product_id` → product**.

| Поле | Тип | Описание |
|---|---|---|
| id | INTEGER PK | Идентификатор |
| code | VARCHAR UNIQUE | Код контура: `prod`, `preprod`, `test`, `dev` |
| name | VARCHAR | Название контура: Продуктивный, ПреПродуктивный, Тестовый, Разработка |

### Таблица `product_environment`

JPA: `ProductEnvironment` (API «окружение приложения» в паре продукт–контур). **OKD, ВМ и pod** — в дочерних таблицах `okd`, `virtual_machine`, `okd_pod` (см. §3.6 и реестр).

| Поле | Тип | Описание |
|---|---|---|
| id | INTEGER PK | Идентификатор |
| product_id | INTEGER FK → product | Продукт |
| environment_id | INTEGER FK → environment | Контур — **только** в составе этой строки; **`container` не ссылается** на `product_environment` / `environment` (контур сервиса — транзитивно) |
| keycloak_realm | VARCHAR | Keycloak realm продукта в данном контуре |

_Ограничение уникальности: `(product_id, environment_id)`_

### Таблица `okd`

JPA: `OkdEntity`. Не более **одной** строки на `product_environment` (`product_environment_id` UNIQUE).

| Поле | Тип | Описание |
|---|---|---|
| id | INTEGER PK | Идентификатор |
| product_environment_id | INTEGER FK → product_environment (UNIQUE, ON DELETE CASCADE) | Пара продукт+контур |
| namespace | VARCHAR | Namespace OKD для шаблонов (`{namespace}`) |

### Таблица `virtual_machine`

JPA: `VirtualMachineEntity`.

| Поле | Тип | Описание |
|---|---|---|
| id | INTEGER PK | Идентификатор |
| product_environment_id | INTEGER FK → product_environment (ON DELETE CASCADE) | Пара продукт+контур |
| host_name | VARCHAR | Имя хоста (опционально) |
| ip | VARCHAR | IP (опционально) |

### Таблица `okd_pod`

JPA: `OkdPodEntity` (**@ManyToOne** на `MonitoredService`; у `MonitoredService` **не** задаётся коллекция `okdPod` / обратная связь наружу). **Единственная** в модели **ссылка на** `container` со стороны OKD-учёта. **Без** FK на `environment` / `product_environment`.

| Поле | Тип | Описание |
|---|---|---|
| id | INTEGER PK | Идентификатор |
| okd_id | INTEGER FK → okd (ON DELETE CASCADE) | OKD-контекст |
| container_id | INTEGER FK → container | **Единственный** FK **на** `container` в связке `okd` / `okd_pod` (обратно — нет) |

Лимиты CPU/RAM для анализа и правил — из **метрик** (например Prometheus), не из этой таблицы.

### Таблица `container`

JPA: `MonitoredService` (имя таблицы **`container`**, не `monitored_service`). **Реквизиты:** **`id`**, **`product_id`**, **`code`**, **`name`**. Есть FK **на** `product` (`container.product_id`). **Нет** `environment_id` и **нет** ссылки **на** `product_environment`. Контекст для шаблонов — транзитивно (см. §3.1) и через **`metric_catalog`**. **На** `okd_pod` **не** ссылается (только `okd_pod` → `container`).

| Поле | Тип | Описание |
|---|---|---|
| id | INTEGER PK | Идентификатор |
| product_id | INTEGER FK → product | Продукт (Application) — область уникальности `code` |
| code | VARCHAR | Уникальный код (`{container}`); машиночитаемый идентификатор в шаблонах |
| name | VARCHAR | Имя для отображения и `{hostname}` (см. §3.1) |

_Ограничение уникальности: **`(product_id, code)`**._

### Таблица `metric_catalog`

JPA: `MetricCatalog`.

| Поле | Тип | Описание |
|---|---|---|
| id | INTEGER PK | Идентификатор |
| code | VARCHAR | Код метрики (например, `CPU_USAGE`, `KC_LOGIN`) |
| name | VARCHAR | Название метрики |
| description | TEXT | Описание |
| unit | VARCHAR | Единица измерения (cores, bytes, %, count) |
| infra_type | VARCHAR | Тип инфраструктуры: `okd` (namespace), `okd_container` (контейнеры OKD), `vm`, `docker`, `keycloak` |
| aggregation | VARCHAR | Политика агрегации: `max` (по умолчанию), `min`, `avg`, `last` |
| handler_type | VARCHAR NOT NULL | Тип обработчика: `prometheus` (по умолчанию), `keycloak`, `docker` |
| default_request_template | JSON | Шаблон запроса с переменными `{namespace}`, `{container}`, `{hostname}`, `{node-exporter-port}` и т.д. |

_Ограничение уникальности: `(code, infra_type)`_

### Таблица `container_collect_config`

JPA: `MetricCollectConfig` (имя таблицы: `container_collect_config`).

| Поле | Тип | Описание |
|---|---|---|
| id | INTEGER PK | Идентификатор |
| metric_id | INTEGER FK → metric_catalog | Метрика |
| container_id | INTEGER FK → container | Контейнер |
| handler_type | VARCHAR | Тип обработчика: `prometheus`, `keycloak`, `docker` |
| request_data | JSON | Индивидуальный шаблон запроса (`null` = использовать `default_request_template`) |
| interval_sec | INTEGER | Интервал сбора в секундах |
| enabled | BOOLEAN | Активен ли конфиг |

_Если `enabled = false` для метрики, участвующей в формуле правила, — правило к данному контейнеру не применяется._

### Таблица `metrics`

JPA: `MetricPoint`; составной идентификатор — `MetricPointId` (`ts` + `collect_target_id` + `metric_id`).

| Поле | Тип | Описание |
|---|---|---|
| ts | TIMESTAMPTZ PK, часть ключа | Временная метка (срез / агрегация) |
| container_id | INTEGER PK FK → container, часть ключа | Контейнер |
| metric_id | INTEGER PK FK → metric_catalog, часть ключа | Метрика |
| value | DOUBLE PRECISION | Агрегированное значение |

### Таблица `product_env_metric_config`

JPA: `ProductEnvMetricConfig`.

Настройка Keycloak-метрики в разрезе продукта и контура (через `product_environment`):

| Поле | Тип | Описание |
|---|---|---|
| id | INTEGER PK | Идентификатор |
| product_environment_id | INTEGER FK → product_environment (CASCADE) | Конфигурация продукт+контур |
| metric_id | INTEGER FK → metric_catalog | Метрика (`infra_type='keycloak'`) |
| enabled | BOOLEAN | Активен ли сбор |
| request_data | JSON | Индивидуальный шаблон запроса (`null` = использовать `default_request_template`) |

_Ограничение уникальности: `(product_environment_id, metric_id)`_
_При добавлении новой Keycloak-метрики в каталог — запись создаётся для всех существующих `product_environment` с `enabled = false`._

### Таблица `app_metrics`

Отдельной JPA-сущности в перечисленных классах нет: доступ через JDBC / нативные запросы в сервисах (например, Keycloak-аналитика).

Результаты сбора Keycloak-метрик в разрезе пары **продукт+контур** (`product_environment`), логина и realm. Хранит как агрегаты (login=`''`), так и детализацию по пользователям. **Прямого** столбца `environment_id` **нет** — контур определяется по **`product_environment_id`**.

| Поле | Тип | Описание |
|---|---|---|
| activity_date | DATE PK | Дата сбора (без времени) |
| product_environment_id | INTEGER PK FK → product_environment (CASCADE) | Пара продукт+контур |
| metric_id | INTEGER PK FK → metric_catalog | Метрика |
| login | VARCHAR(255) PK | Логин пользователя (``''`` для агрегата по realm) |
| realm | VARCHAR(255) PK | Keycloak realm |
| url | VARCHAR(512) PK | URL запроса к Keycloak Events API |
| value | FLOAT | Значение метрики (количество событий) |

_Составной первичный ключ: `(activity_date, product_environment_id, metric_id, login, realm, url)`_
_При повторной записи значение суммируется (DO UPDATE SET value = value + EXCLUDED.value)._

### Таблица `collector_run_log`

JPA: `CollectorRunLog`.

Журнал запусков коллекторов (CLI, UI/API).

| Поле | Тип | Описание |
|---|---|---|
| id | INTEGER PK | Идентификатор запуска |
| collector_type | VARCHAR(32) | Ключ коллектора: `prometheus`, `keycloak`, `docker` |
| trigger_source | VARCHAR(16) | Источник: `cli`, `api` |
| days | INTEGER | Число календарных дней сбора (без текущих суток) |
| date_slice_from | DATE | Начало среза дат |
| date_slice_to | DATE | Конец среза дат |
| started_at | TIMESTAMPTZ | Время старта |
| iteration_finished_at | TIMESTAMPTZ | Время завершения итерации (если заполняется коллектором) |
| completed_at | TIMESTAMPTZ | Время завершения записи в БД |
| status | VARCHAR(16) | Например: `running`, `success`, `failed` |
| service_metrics_count | INTEGER | Число затронутых/записанных строк в `metrics` (по реализации коллектора) |
| app_metrics_count | INTEGER | Число затронутых/записанных строк в `app_metrics` |
| error_message | TEXT | Текст ошибки при неуспехе |
| product_id | INTEGER FK → product (nullable) | Опциональное ограничение сбора по продукту (без уточнения контура) |
| product_environment_id | INTEGER FK → product_environment (nullable) | Опциональное ограничение по паре продукт+контур (**без** отдельного `environment_id`) |
| container_id | INTEGER FK → container (nullable) | Ограничение по контейнеру |

_Индекс по `started_at` для выборки последних запусков._

### Таблица `recommendation_rule`

JPA: `RecommendationRule`.

| Поле | Тип | Описание |
|---|---|---|
| id | INTEGER PK | Идентификатор |
| name | VARCHAR | Название правила |
| infra_type | VARCHAR | Тип инфраструктуры: `okd` (namespace), `okd_container` (контейнеры OKD), `vm`, `docker`, `keycloak` |
| result_status | VARCHAR | Итоговый статус: `add_cpu`, `add_ram`, `reduce_cpu`, `reduce_ram`, `ok`, `security_review` |
| formula | TEXT | Формула с кодами метрик (`CPU_USAGE / CPU_LIMITS > 0.85`) |
| description | TEXT | Описание / комментарий |
| priority | INTEGER | Порядок проверки (меньше — выше приоритет) |
| enabled | BOOLEAN | Активно ли правило |

---

## 9. REST API — эндпоинты

**Реализация:** Spring Web MVC; набор классов `*WebController` в пакете **`com.infraadvisor.controller`** — см. **§9.0**. Для многих путей включено совпадение с **завершающим `/`** (`WebConfig`). **OpenAPI 3:** `GET /swagger-ui.html`, `GET /v3/api-docs` (springdoc).

### 9.0 Классы контроллеров (актуальное разбиение)

Логика распределена по нескольким классам при **неизменных URL**. Ориентир для разработчиков:

| Зона | Классы (`…controller` package) |
|---|---|
| Версия API, read-only справочники | `DomainMetaWebController` |
| Продукты, контуры, PEC | `ProductWebController`, `EnvironmentWebController`, `ProductEnvWebController` |
| Сервисы (`container`), привязка к OKD | `ServiceWebController`, `OkdPodWebController` |
| OKD, виртуальные машины | `OkdWebController`, `VmWebController`, `VirtualMachineMetricsWebController` |
| Каталог метрик, конфиги сбора, точки, импорт, CSV | `MetricCatalogWebController`, `CollectConfigWebController`, `MetricPointsWebController`, `CollectTargetWebController`, `InfraImportWebController`, `CsvWebController` |
| Операции, коллекторы, Keycloak | `OpsWebController`, `CollectorWebController`, `KeycloakWebController` |
| Анализ, правила, пороги | `AnalyzeWebController`, `RecommendationRuleWebController`, `RuleThresholdWebController` |

### Сервис и версия
| Метод | URL | Описание |
|---|---|---|
| GET | `/api/version` | Версия / билд бэкенда |

### Справочники (read-only)
| Метод | URL | Описание |
|---|---|---|
| GET | `/dict/handler-types` | Значения `handler_type` |
| GET | `/dict/aggregation-policies` | Политики `aggregation` |
| GET | `/dict/infra-types` | Значения `infra_type` |

### Продукты
| Метод | URL | Описание |
|---|---|---|
| GET | `/product`, `/product/` | Список продуктов |
| GET | `/product/{id}` | Получить продукт |
| POST | `/product` | Создать продукт |
| PUT | `/product/{id}` | Обновить продукт |
| DELETE | `/product/{id}` | Удалить продукт |

### Контуры
| Метод | URL | Описание |
|---|---|---|
| GET | `/environment`, `/environment/` | Список контуров |
| GET | `/environment/{id}` | Получить контур |
| POST | `/environment` | Создать контур |
| PUT | `/environment/{id}` | Обновить контур |
| DELETE | `/environment/{id}` | Удалить контур |

### Конфигурация продукта в контуре (`product_environment`)
| Метод | URL | Описание |
|---|---|---|
| GET | `/product-env-config` | Список (фильтры: `product_environment_id`, `product_id`, `environment_id`) |
| GET | `/product-env-config/{id}` | Получить конфиг |
| POST | `/product-env-config` | Создать |
| PUT | `/product-env-config/{id}` | Обновить |
| DELETE | `/product-env-config/{id}` | Удалить |

### Keycloak-метрики продукта в контуре
| Метод | URL | Описание |
|---|---|---|
| GET | `/product-env-config/{cid}/metrics` | Список метрик с `enabled` и шаблоном |
| PATCH | `/product-env-config/{cid}/metrics/{mid}/toggle` | Вкл/выкл метрику |
| POST | `/product-env-config/{cid}/metrics/{mid}/template` | Сохранить `request_data` |
| PATCH | `/product-env-config/{cid}/metrics/{mid}/reset-template` | Сброс к шаблону каталога |

### Сервисы мониторинга (таблица `container`, API: **service**)
| Метод | URL | Описание |
|---|---|---|
| GET | `/service` | Список сервисов; фильтры query — см. исходник `ServiceWebController` |
| GET | `/service/{id}` | Получить сервис |
| POST | `/service` | Создать |
| PUT | `/service/{id}` | Обновить |
| DELETE | `/service/{id}` | Удалить |
| GET | `/service/{id}/metrics` | Метрики и статусы конфигов для сервиса |
| POST | `/service/{id}/metrics/init` | Инициализация конфигов сбора |
| PATCH | `/service/{sid}/metrics/{mid}/toggle` | Вкл/выкл метрику для сервиса |

### OKD, виртуальные машины, привязки pod
| Метод | URL | Описание |
|---|---|---|
| GET | `/okd` | Список OKD (фильтры `product_id`, `environment_id`) |
| POST | `/okd` | Создать OKD (namespace) для пары продукт+контур |
| PATCH | `/okd/{id}` | Изменить namespace |
| DELETE | `/okd/{id}` | Удалить OKD |
| GET | `/okd/{id}/metrics` | Метрики уровня OKD |
| POST | `/okd/{id}/metrics/init` | Инициализация |
| PATCH | `/okd/{oid}/metrics/{mid}/toggle` | Вкл/выкл |
| GET | `/virtual-machine` | Список ВМ |
| POST | `/virtual-machine` | Создать ВМ |
| PATCH | `/virtual-machine/{id}` | Обновить |
| DELETE | `/virtual-machine/{id}` | Удалить |
| GET | `/virtual-machine/{id}/metrics` | Метрики ВМ |
| POST | `/virtual-machine/{id}/metrics/init` | Инициализация |
| PATCH | `/virtual-machine/{vid}/metrics/{mid}/toggle` | Вкл/выкл |
| POST | `/okd-pod` | Привязка сервиса к OKD |
| PATCH | `/okd-pod/{id}` | Обновить привязку |
| DELETE | `/okd-pod/{id}` | Удалить привязку |

### Каталог метрик
| Метод | URL | Описание |
|---|---|---|
| GET | `/metric-catalog`, `/metric-catalog/` | Список (query `limit`) |
| GET | `/metric-catalog/{id}` | Получить метрику |
| POST | `/metric-catalog` | Создать |
| PUT | `/metric-catalog/{id}` | Обновить (в т.ч. `default_request_template`) |
| DELETE | `/metric-catalog/{id}` | Удалить |

### Значения метрик
| Метод | URL | Параметры | Описание |
|---|---|---|---|
| GET | `/metric`, `/metric/` | **`service_id`**, **`metric_id`**, **`from_ts`**, **`to_ts`**; опционально **`page`**, **`size`** | Ряд из **`metrics`** через **`MetricSeriesService`** (макс. 92 дня) |

### Конфиги сбора (`MetricCollectConfig`)
| Метод | URL | Описание |
|---|---|---|
| GET | `/collect-config` | Список |
| GET | `/collect-config/{id}` | Получить |
| POST | `/collect-config` | Создать |
| PUT | `/collect-config/{id}` | Обновить |
| DELETE | `/collect-config/{id}` | Удалить |
| POST | `/collect-config/upsert` | Upsert по ключу связи |
| PATCH | `/collect-config/{id}/reset-template` | Сброс `request_data` |
| POST | `/collect-config/update_request_data_prometheus` | Массовое обновление Prometheus-шаблонов |
| POST | `/collect-config/batch_create_collect_config_for_all_services` | Создать конфиги для всех сервисов |

### Правила рекомендаций
| Метод | URL | Описание |
|---|---|---|
| GET | `/recommendation-rules` | Список |
| POST | `/recommendation-rules` | Создать |
| PUT | `/recommendation-rules/{id}` | Обновить (частично через JSON) |
| DELETE | `/recommendation-rules/{id}` | Удалить |

### Анализ (вычисление рекомендаций)
| Метод | URL | Тело / параметры | Описание |
|---|---|---|---|
| POST | `/analyze` (со слэшем на конце путь тоже принимается благодаря настройке Spring) | JSON: `from_ts`, `to_ts`; опционально `container_id`, `product_environment_id`, `product_id`+`environment_id`, `infra_type` | **`AnalysisService`** |

### Загрузка Prometheus в `metrics`
| Метод | URL | Тело / параметры | Описание |
|---|---|---|---|
| POST | `/metric/load`, `/metric/load/` | JSON: обязательны `metric_id`, `from_ts`, `to_ts`; опционально `step_sec` (по умолчанию 60). Цель: **`collect_target_id`** **или** **`infra_type`** + один из **`container_id`** \| **`virtual_machine_id`** \| **`okd_id`**. Только `handler_type=prometheus`. | **`MetricLoadService`**: merge шаблонов, `query_range`, `response_parse`, upsert в `metrics` |

### Коллекторы: пробы, журнал, запуск
| Метод | URL | Параметры / тело | Описание |
|---|---|---|---|
| GET | `/collector/test-ui` | — | UI-данные для проб |
| POST | `/collector/test-request` | JSON | **`CollectorProbeService`** |
| GET | `/report/metric-probe` | `limit?`, `infra_type?` | Отчёт проб |
| GET | `/collector/runs` | `limit` (1…200) | Журнал **`collector_run_log`** |
| POST | `/collector/run` | *(любое тело)* | **HTTP 501** — фоновый запуск не реализован; внешний планировщик или **`POST /metric/load`** |

### Активность Keycloak
| Метод | URL | Параметры | Описание |
|---|---|---|---|
| GET | `/keycloak/user-activity` | `from_date`, `to_date`, `metric`, `user?`, `env_id?`, `breakdown?` | Пивот |
| GET | `/keycloak/users-summary` | `from_date`, `to_date`, `metric`, `env_id?` | Сводка по пользователям |

---

## 10. Технический стек

### Бэкенд

| Компонент | Технология |
|---|---|
| Web-фреймворк | **Spring Boot 3.3**, Spring Web MVC |
| База данных | PostgreSQL 15.7 |
| ORM | **Spring Data JPA** (Hibernate) |
| Доп. доступ к БД | **Spring `JdbcTemplate`** (часть отчётов и `MetricLoadService`) |
| Валидация | Jakarta Validation, Jackson |
| Документация API | **springdoc-openapi** (Swagger UI) |
| Сборка | **Maven** (`pom.xml`, Java **17**) |
| Движок формул | **`FormulaEvaluator`** |
| Шаблоны Prometheus | **`JsonMerge`**, **`MetricLoadService.buildTemplateVars`** |
| Сервер | Встроенный Tomcat (Spring Boot) |

### Фронтенд

| Компонент | Технология |
|---|---|
| Фреймворк | Alpine.js 3 |
| Графики | Chart.js 4 |
| Экспорт Excel | SheetJS (xlsx) 0.18.5 |
| Раздача статики | nginx 1.27-alpine |
| Роутинг | Hash-based (`#/page`) |
| Стили | Чистый CSS |
| Модальные окна и уведомления | `modal.js`, `confirm.js`, `notify.js`; правила — **§7.8** (без `window.confirm` / `alert` / `prompt` в пользовательских сценариях) |

### Инфраструктура

| Компонент | Технология |
|---|---|
| Контейнеризация | Docker / Docker Compose |
| Оркестрация | OKD (OpenShift / Kubernetes) |
| Планировщик коллектора | Kubernetes CronJob / cron |
| Источник метрик | Prometheus (PromQL) |
| Авторизация пользователей | Keycloak |

---

## 11. Структура проекта

```
InfraAdvisor/
├── pom.xml                              # Maven, Spring Boot parent 3.3.x, springdoc
├── src/main/java/com/infraadvisor/
│   ├── InfraAdvisorApplication.java
│   ├── config/                          # WebConfig, OpenApiConfig, AppProperties
│   ├── controller/                      # *WebController — см. docs/SPECIFICATION.md §9.0
│   ├── domain/                          # JPA-сущности (ProductEnvironment, OkdEntity, MetricCatalog, …)
│   ├── repository/                    # Spring Data JPA (+ кастомные запросы)
│   ├── service/                         # AnalysisService, MetricLoadService, KeycloakAnalyticsService, …
│   ├── service/prometheus/              # PrometheusRangeQueryClient, PrometheusResponseParser
│   ├── dto/, exception/, util/
│   └── resources/application.yml
├── src/test/java/…                      # JUnit 5, Testcontainers (PostgreSQL)
├── src/main/resources/db/migration/     # Flyway: схема + справочники/каталог (в т.ч. response_parse)
├── docs/
│   └── prometheus-templates-catalog.md
├── docker/
│   └── ui/static/                       # Alpine.js SPA (index.html, app.js, app.css)
├── docker-compose.dev.yml
├── docker-compose.local.yml
└── docs/SPECIFICATION.md
```

Исторический **Python**-проект (`metrics-app/`, `app/collectors/`, Alembic) при необходимости хранится отдельно; на эту кодовую базу он **не** ссылается.

---

## 12. Локальный запуск для разработки

### 12.1 Запуск полного стека в Docker (рекомендуется)

Поднимает PostgreSQL (пустая БД), затем **Spring Boot** накатывает **Flyway** (профиль `docker`), затем UI — см. `docker-compose.dev.yml`:

```bash
docker compose -f docker-compose.dev.yml up -d --build
```

| Сервис | URL |
|---|---|
| UI (Alpine.js SPA) | http://localhost:4200 |
| API (Spring Boot) | http://localhost:8080 |
| Swagger UI (springdoc) | http://localhost:8080/swagger-ui.html |
| OpenAPI JSON | http://localhost:8080/v3/api-docs |
| PostgreSQL | localhost:5432 |

В `docker-compose.dev.yml` для сервиса `ui` смонтированы `./docker/ui/static/index.html`, `app.js`, `app.css` — правки этих файлов на хосте видны в контейнере **без пересборки образа** (достаточно обновить страницу в браузере).

Пересобрать образ UI имеет смысл при изменении `Dockerfile` или зависимостей в образе:
```bash
docker compose -f docker-compose.dev.yml up -d --build ui
```

Применить изменения бэкенда после правок Java:
```bash
docker compose -f docker-compose.dev.yml up -d --build app
```

### 12.2 Запуск только БД (локальная разработка Java/UI)

```bash
docker compose -f docker-compose.local.yml up -d
```

Затем запускать бэкенд и фронтенд локально:

```bash
# Бэкенд (Flyway накатит схему на пустую БД при старте)
mvn -q spring-boot:run
# либо с профилем / переменными из .env — см. README и application.yml
```

Тесты с БД: **`mvn -DskipITs=false verify`** (Testcontainers + Flyway + `fill_data_tests.sql` в IT).

### 12.3 Переменные окружения

| Переменная | Описание | Значение в dev |
|---|---|---|
| `POSTGRES_HOST` | Хост PostgreSQL | `postgres` (docker) / `localhost` (local) |
| `POSTGRES_PORT` | Порт | `5432` |
| `POSTGRES_DB` | База данных | `infra_advisor` |
| `POSTGRES_USER` | Пользователь | `metrics` |
| `POSTGRES_PASS` | Пароль | `metrics` |
| `PROM_URL` | URL Prometheus | `http://localhost:9090` |
| `KEYCLOAK_URL` | URL Keycloak | `http://localhost:8080` |
| `NODE_EXPORTER_PORT` | Порт node-exporter на VM | `9100` |

---

### 12.4 Тестовые и демо-данные

Для **Java**-ветки схема и справочники накатываются **Flyway** (`db/migration/`); инфраструктура (продукты/OKD/VM/контейнеры) создаётся пользователем через импорт; в интеграционных тестах после Flyway выполняется **`src/test/resources/fill_data_tests.sql`**. Исторический сценарий **`seed_dev_data.py`** относится к Python-проекту и в этом репозитории может отсутствовать.

---

## 13. Миграции базы данных

**Актуально для репозитория `InfraAdvisor`:** схема и справочники задаются **Flyway** (`src/main/resources/db/migration/V*.sql`). Ниже — **архивный** перечень ревизий **Alembic** из постановки Python-версии (полезен для понимания эволюции схемы при миграции данных):

| Версия | Описание |
|---|---|
| `60718bf968f5` | Начальная схема (metric_catalog, container, metrics, collect_config) |
| `a6fe132ea7c5` | Добавлено поле `env` в `metrics` |
| `b3c1d2e4f5a6` | Добавлены таблицы `product`, `environment`, `product_environment`, `recommendation_rule`; расширена `container` |
| `c4d5e6f7a8b9` | Уникальное ограничение на `container_collect_config(container_id, metric_id)` |
| `d5e6f7a8b9c0` | Добавлен `metric_id` в `recommendation_rule` |
| `e6f7a8b9c0d1` | Уникальное ограничение на `metric_catalog(code, infra_type)` |
| `f1a2b3c4d5e6` | Добавлено поле `aggregation` в `metric_catalog` |
| `g8h9i0j1k2l3` | Добавлена таблица `keycloak_user_activity` |
| `h9i0j1k2l3m4` | Добавлено поле `handler_type` в `metric_catalog` (NOT NULL, default `prometeus`; затем `v0w1x2y3z4a5` приводит к `prometheus`) |
| `v0w1x2y3z4a5` | Переименование устаревшего `prometeus` → `prometheus` в `metric_catalog` и `container_collect_config` |
| `i0j1k2l3m4n5` | В таблице `container` оставлены `id`, `product_id`, `code`, `name` (и уникальность `(product_id, code)`); остальные реквизиты удалены (в т.ч. `description`, `host_ip`, `infra_type`, внешние ключи в окружение) |
| `j1k2l3m4n5o6` | Добавлено поле `vm_namespace` в `product_environment` |
| `k2l3m4n5o6p7` | Добавлена таблица `product_env_metric_config` (Keycloak-метрики в разрезе продукт+контур) |
| `l3m4n5o6p7q8` | Добавлена временная таблица `product_env_metrics` (заменена в следующей миграции) |
| `m4n5o6p7q8r9` | Удалена `product_env_metrics`; создана таблица `app_metrics` (`ts, product_id, environment_id, metric_id, value`) |
| `n5o6p7q8r9s0` | Добавлены поля `login`, `realm`, `url` в таблицу `app_metrics` |
| `o6p7q8r9s0t1` | Удалено поле `description` из `environment`; `app_metrics`: `ts`→`activity_date (DATE)`, расширенный составной PK, `login`/`realm`/`url` NOT NULL; удалена таблица `keycloak_user_activity` |
| `p7q8r9s0t1u2` | Удалено поле `env` из таблицы `metrics` (среда — не из полей `container`; при необходимости через `okd_pod` → `okd` → `product_environment` и область запуска) |
| `q8r9s0t1u2v3` | Удалено поле `notes` из `product_environment`; удалены поля `metric_id`, `condition`, `threshold_value` из `recommendation_rule` (только формульные правила) |

---

## 14. Статус разработки

| Компонент | Статус |
|---|---|
| **БД и миграции** | |
| Таблицы `product`, `environment`, `product_environment` (Keycloak-поля; OKD/ВМ в дочерних таблицах) | ✅ По постановке §8 |
| Таблица `container` (только `id`, `code`, `name`) | ✅ По постановке §8 |
| Таблица metric_catalog (aggregation, handler_type, default_request_template) | ✅ Реализована |
| Таблица container_collect_config | ✅ Реализована |
| Таблица `collect_target` + `metrics` (`collect_target_id`) | ✅ Реализованы |
| Таблица recommendation_rule (только formula-правила; без metric_id/condition/threshold) | ✅ Реализована |
| Таблица app_metrics (activity_date PK, login/realm/url NOT NULL) | ✅ Реализована |
| Таблица product_env_metric_config (Keycloak-метрики по продукту/контуру) | ✅ Реализована |
| Таблица `collector_run_log` (журнал запусков коллекторов) | ✅ Реализована |
| Flyway `db/migration` + `fill_data_tests.sql` в IT | ✅ Используются |
| **REST API (Spring Boot)** | |
| CRUD продуктов, контуров, `product_environment`, сервисов (`/service`), OKD, ВМ, okd_pod | ✅ Реализован |
| CRUD каталога метрик (включая default_request_template) | ✅ Реализован |
| CRUD конфигов сбора (upsert, reset-template, batch) | ✅ Реализован |
| CRUD Keycloak-метрик продукта (`/product-env-config/.../metrics`) | ✅ Реализован |
| CRUD правил рекомендаций | ✅ Реализован |
| `POST /analyze` (рекомендации по формулам, фильтры в теле) | ✅ Реализован |
| `POST /metric/load` (Prometheus `query_range` → разбор `response_parse` → `metrics`) | ✅ Реализован |
| `GET /collector/runs`; `POST /collector/run` → **501** | ✅ Журнал + заглушка запуска |
| Эндпоинты `/keycloak/user-activity`, `/keycloak/users-summary` | ✅ Реализованы |
| OpenAPI / Swagger (**springdoc**) | ✅ Реализован |
| `GlobalExceptionHandler` (JSON `detail`) | ✅ Реализован |
| **Бизнес-логика** | |
| FormulaEvaluator (AST) | ✅ Реализован |
| Подстановки в шаблонах Prometheus (`MetricLoadService`, `JsonMerge`, `InfraMapping` в UI) | ✅ Реализованы |
| Учёт политики aggregation в `POST /analyze` | ✅ Реализован |
| Пропуск правила при отключённой метрике | ✅ Реализован |
| **Веб-интерфейс (Alpine.js SPA)** | |
| Shell / навигация / hash-роутинг | ✅ Реализован |
| Дашборд | ✅ Реализован |
| Список сервисов (с фильтрами) | ✅ Реализован |
| Детализация сервиса (графики + рекомендации) | ✅ Реализован |
| Страница «Активность» (Keycloak) — пивот-таблица | ✅ Реализована |
| Страница «Активность» — фильтр по контуру (обяз.) + URL | ✅ Реализован |
| Страница «Активность» — разбивка по пользователям | ✅ Реализована |
| Страница «Активность» — сводная таблица пользователей | ✅ Реализована |
| Страница «Активность» — экспорт в Excel | ✅ Реализован |
| Страница «Параметры сбора метрик» — просмотр/редактирование запросов | ✅ Реализована |
| Страница «Параметры сбора метрик» — отображение шаблона с подстановками | ✅ Реализовано |
| Страница «Журнал запусков коллекторов» — запуск сбора и история | ✅ Реализована |
| Страница «Параметры сбора метрик» — справка по переменным при редактировании | ✅ Реализована |
| Конфигурация — все вкладки с фильтрами | ✅ Реализована |
| Конфигурация — редактирование default_request_template каталога | ✅ Реализовано |
| Конфигурация — управление контурами продукта (okd/vm namespace, keycloak_realm) | ✅ Реализовано |
| Конфигурация — Keycloak-метрики продукта (enable/disable, шаблон с подстановкой {realm}) | ✅ Реализовано |
| Конфигурация — вкладка «Справочники» (read-only) | ✅ Реализована |
| Модальные окна / подтверждения / тосты по правилам **§7.8** | ✅ Реализовано (`modal.js`, `confirm.js`, `notify.js`) |
| **Инфраструктура** | |
| docker-compose.dev.yml (полный стек) | ✅ Реализован |
| docker-compose.local.yml (только PostgreSQL) | ✅ Реализован |
| Dockerfile бэкенда (JVM / Spring Boot — см. compose) | ✅ Реализован |
| Dockerfile UI (многоэтапный, nginx + alpine.js + chart.js + xlsx) | ✅ Реализован |
| Демо-скрипт заполнения объектов | ⛔ Не используется (инициализация только через импорт) |
| **Не реализовано (опционально)** | |
| Встроенный фоновой массовый коллектор (как Python `run_collector.py`) | ⬜ Заменён на **`POST /metric/load`** + внешний планировщик |
| Авторизация пользователей в UI | ⬜ Не реализована |
| Grafana-дашборды | ⬜ Опционально |

---

## Приложение G. Шаблоны Prometheus (`vm` / `okd` / `okd_container`) и проверка vmselect

**Источник ответов (апрель 2026):** к `https://vmselect.dp.nlmk.com/select/0/prometheus/api/v1/query_range` выполнялись запросы с подстановками **`namespace=inplan-dev`**, **`container=bff`**, **`instance=nl-sd-snp-ap8:9100`**, окно 1–7 суток, `step=3600`. Для проверенных метрик из каталога фактический **`data.resultType` = `matrix`**: у VM и OKD-контейнера — серии с лейблами (`instance` / `namespace`+`container`+`pod`); у **`sum(kube_resourcequota{...})`** — одна серия с **пустым** объектом **`metric` (`{}`)**, поэтому для **`okd`** в `response_parse` используется **`series.mode": "all"`**, а не фильтр по `namespace` в лейблах ряда.

**Полные JSON** (`query` + `response_parse`) для всех кодов **`VM_*`**, **`NS_QUOTA_*`**, метрик **`okd_container`** из `metric_catalog` — в файле [`docs/prometheus-templates-catalog.md`](docs/prometheus-templates-catalog.md) (копирование в `default_request_template` или merge через `||` в SQL).

Кратко по семействам:

| `infra_type` | `response_parse.series` | `per_timestamp_reduce` |
|--------------|---------------------------|-------------------------|
| **`vm`** | `"mode":"label_match"`, `"label_match":{"instance":"{hostname}:{node-exporter-port}"}` | `max`, для **`VM_MEM_AVAIL`**, **`VM_FS_AVAIL`**, **`VM_FS_INODES`** — **`min`** (согласовано с агрегацией «минимум» в каталоге на период анализа) |
| **`okd`** | `"mode":"all"` (лейблы ряда пустые после `sum`) | `max` |
| **`okd_container`** | `"label_match":{"namespace":"{namespace}","container":"{container}"}` | `max` (несколько подов → одно значение на timestamp) |

**`RESTARTS`:** в каталоге (`V6__seed_metric_catalog.sql`) запрос приведён к виду с **`container=\"{container}\"`**, чтобы `label_match` по контейнеру был осмысленным; ранее сумма только по `namespace` давала десятки рядов без лейбла `container`.

**Период и запись в БД:** диапазон и `step` задаются вызовом **`POST /metric/load`**, не полями шаблона; в **`metrics`** пишутся пары **`ts` + `value`** из массива **`values`** (по одной строке на точку).

---

*Документ актуален на дату: май 2026*

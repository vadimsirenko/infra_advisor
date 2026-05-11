## База данных (PostgreSQL): схема и правила

Навигация: `INDEX.md`

Если вы впервые в проекте, сначала пробегитесь по `GLOSSARY.md`, чтобы термины совпали с тем, что написано ниже.

### 1) Где “источник истины”

- **Схема и справочники (DDL + сиды каталога/правил)** — Flyway: `src/main/resources/db/migration/` — стартовая цепочка **`V1__core_tables.sql` … `V7__seed_rules_metric_coeff.sql`**, затем **`V8__infra_csv_import_function.sql`** (функция PostgreSQL `infra_apply_csv_import(jsonb)` для импорта инфраструктуры из CSV через API). Дальше по цепочке, среди прочего: очередь прогона анализа — **`V35__analysis_snapshots.sql`** (таблица `analysis_run`; ранее в той же миграции создавались вспомогательные таблицы по прогону — они сняты с **`V44__drop_legacy_analysis_recommendation_and_sizing.sql`**), единый снэпшот по `collect_target` — **`V40__resource_analysis_snapshot.sql`**, одноразовые чистки перед отказом от legacy — **`V41`**, **`V42`**, один `analysis_run` на `collect_target_id` — **`V43__prune_analysis_run_per_collect_target.sql`**, удаление legacy-таблиц по прогону — **`V44`**, уникальность `analysis_run` по `collect_target_id` — **`V45__analysis_run_unique_per_collect_target.sql`**, индексы производительности и выравнивание `infra_type` в снэпшотах — **`V46__performance_indexes.sql`**. Уже применённые версии в `flyway_schema_history` **не переписывают**; смена порядка или содержимого накатанных файлов ломает валидацию — нужна новая БД или осознанный `repair`/baseline по политике команды.
- **Демо-данные**: в проекте **не используются**. Продукты/OKD/VM/контейнеры создаются пользователем через импорт (см. `infra_apply_csv_import(jsonb)`).
- **Тестовые объекты и ряды `metrics`** — `src/test/resources/fill_data_tests.sql` (только интеграционные тесты).

Порядок действий при изменении БД — в **`CONTRIBUTING.md` §2**.

В dev (docker compose) при **первом** запуске Postgres получает пустой каталог данных в томе; при старте приложения выполняется Flyway. Повторные `up --build` **сохраняют том** — см. **`LOCAL_RUN.md` §2.1** (обновление образов при уже существующей БД).

### 2) Главная идея модели

- Система хранит **справочники и настройки** (продукты/контуры/сервисы, каталог метрик, правила).
- Система хранит **точки метрик** в таблице `metrics`, но не “сырые” временные ряды Prometheus целиком.
- “Куда писать метрику” определяет **цель сбора** `collect_target` (container/vm/okd).

### 3) Список таблиц (что за что отвечает)

| Таблица | Назначение |
|---|---|
| `product` | продукты/системы |
| `environment` | контуры (`dev/test/prod`) |
| `product_environment` | пара продукт+контур (в т.ч. `keycloak_realm`) |
| `container` | “сервис” (только `product_id`, `code`, `name`) |
| `okd`, `virtual_machine`, `okd_pod` | инфраструктурный контекст (namespace, VM, привязки сервисов к OKD) |
| `infra_type`, `handler_type`, `aggregation_policy` | справочники “типов” |
| `metric_catalog` | каталог метрик + шаблоны запросов |
| `recommendation_rule` | правила рекомендаций (формулы) |
| `*_collect_config` | настройки сбора и overrides шаблонов |
| `collect_target` | цель сбора (куда “привязать” метрики) |
| `metrics` | точки метрик |
| `app_metrics` | метрики активности (Keycloak-ветка) |
| `collector_run_log`, `collector_run_errors` | журнал/ошибки запусков сборщика; в журнале есть `claimed_at` (захват воркером) для reclaim зависших `running` |
| `analysis_run` | **Очередь** пересчёта анализа (период, infra, ссылки, `collect_target_id`, статусы, агрегаты `load_score` / `has_issues`). После успешного прогона для цели сбора остаётся **не больше одной** строки на `collect_target_id` (текущий успешный прогон; остальные удаляются, см. **`V43`** и воркер). Миграция **`V35__analysis_snapshots.sql`**. |
| `resource_analysis_snapshot` | **Актуальный снэпшот анализа на одну цель сбора**: не больше **одной** строки на `collect_target_id` (UNIQUE). Хранит период `from_ts` / `to_ts`, агрегаты в `metric_context` (JSONB), строку сайзинга `sizing_row` (JSONB), дельты, `load_score`, `has_issues`, `rules_version`, `analyzed_at`. Миграция **`V40__resource_analysis_snapshot.sql`**. |
| `resource_analysis_snapshot_rule` | Правила, привязанные к снэпшоту: `kind = 'FIRED'` (сработавшие, с `competition_rank`) или `kind = 'WINNER'` (победитель по оси `cpu` / `ram` / `disk`, не больше одного на ось). При **нулевых** дельтах сайзинга после выравнивания строки `FIRED` **не создаются** (в БД только заголовок снэпшота). |

### 4) ER-диаграмма (ядро)

```mermaid
erDiagram
  product ||--o{ product_environment : product_id
  environment ||--o{ product_environment : environment_id
  product ||--o{ container : product_id
  product_environment ||--o| okd : product_environment_id
  product_environment ||--o{ virtual_machine : product_environment_id
  okd ||--o{ okd_pod : okd_id
  okd_pod }|--|| container : container_id
  infra_type ||--o{ metric_catalog : infra_type
  handler_type ||--o{ metric_catalog : handler_type
  aggregation_policy ||--o{ metric_catalog : aggregation
  metric_catalog ||--o{ recommendation_rule : uses
  collect_target ||--o{ metrics : collect_target_id
  collect_target ||--o| resource_analysis_snapshot : collect_target_id
  resource_analysis_snapshot ||--o{ resource_analysis_snapshot_rule : snapshot_id
  recommendation_rule ||--o{ resource_analysis_snapshot_rule : recommendation_rule_id
  metric_catalog ||--o{ metrics : metric_id
```

### 4.1) Отдельная схема “метрики” (каталог → конфиги → цель → точки)

```mermaid
flowchart LR
  MC[metric_catalog<br/>код/единицы/aggregation/handler] --> CC[container_collect_config<br/>metric_id+container_id]
  MC --> OKDC[okd_collect_config<br/>metric_id+okd_id]
  MC --> VMC[virtual_machine_collect_config<br/>metric_id+virtual_machine_id]
  CC --> CT[collect_target<br/>infra_type + ссылка]
  OKDC --> CT
  VMC --> CT
  CT --> M[(metrics<br/>metric_date+collect_target_id+metric_id)]
```

### 5) Ключевой узел: `collect_target`

`collect_target` — это “единая цель сбора”. В одной строке ровно **одна** ссылка на объект, плюс `infra_type`.

В миграции `V3__pods_collect_targets.sql` это жёстко контролируется CHECK‑ограничением `collect_target_infra_matches_ref`.

Особенность:

- `infra_type='okd_container'` требует **и** `okd_id`, **и** `container_id` (контекст контура + сервис).

### 6) Таблица `metrics`: почему “1 точка в день”

В таблице `metrics` первичный ключ:

- `(metric_date, collect_target_id, metric_id)`

То есть на одну метрику и цель сбора хранится **одна строка на календарный день**.
Это упрощает аналитику и рекомендации, но ограничивает сценарий “много точек в сутки”.

### 6.1) Важный нюанс: `ts` в `metrics`

В таблице есть и `metric_date`, и `ts`:

- `metric_date` участвует в PK и “режет” данные по календарным дням
- `ts` хранит исходный timestamp точки (или “представитель” дня)

Практическое правило: если вы меняете логику записи/агрегации, держите в голове, что уникальность обеспечивается именно по `metric_date`.

### 6.3) Рост объёма: партиционирование `metrics` (по желанию, не в схеме по умолчанию)

Если таблица `metrics` разрастается на десятки миллионов строк и дольше живёт ретеншн, имеет смысл заранее спланировать **декларативное партиционирование по диапазону `metric_date`** (например, помесячно): проще удалять старые данные (`DROP PARTITION`), уменьшается размер индексов на «горячем» срезе и нагрузка на `VACUUM`. Важно: первичный ключ и `ON CONFLICT` в приложении должны включать ключ партиционирования; миграция — это пересоздание таблицы с переливом данных и переключением имён, а не разовый `ALTER` в проде без окна обслуживания.

### 6.2) Анализ: очередь (`analysis_run`) и единый снэпшот (`resource_analysis_snapshot`)

- **Зачем две «ветки» таблиц.** По `analysis_run` воркер понимает, *что* пересчитать и за какой период; по завершении успешного прогона приложение **перезаписывает** строку в `resource_analysis_snapshot` для соответствующего `collect_target_id` (старая версия снэпшота для этой цели заменяется — отдельной истории успешных снэпшотов в читаемой модели нет).
- **Источник истины для UI и отчётов по анализу** — `resource_analysis_snapshot` + `resource_analysis_snapshot_rule`. Дашборд, «Управление ресурсами», Excel и карточка ресурса читают оттуда; «Обновить» на другой период на карточке — это превью без записи в эти таблицы.
- **Связи в заголовке снэпшота** дублируют контекст для запросов: `infra_type`, при необходимости `virtual_machine_id` / `okd_id` / `container_id`, `product_id`, `environment_id` — в соответствии с типом ресурса.
- **Индексы** на `resource_analysis_snapshot`: по `(infra_type, virtual_machine_id)`, `(infra_type, okd_id)`, `(infra_type, container_id)` (частичные, только где ссылка не NULL), и `(product_id, environment_id)` — см. `V40__resource_analysis_snapshot.sql`. В `resource_analysis_snapshot.infra_type` хранится канонический код из справочника `infra_type` (после **`V46`** одноразово выравниваются возможные расхождения регистра); в запросах фильтруйте по `infra_type IN (...)` без `lower()`, чтобы планировщик использовал B-tree.
- **`analysis_run`:** на непустой `collect_target_id` в БД **ровно одна** строка очереди (уникальный индекс **`V45`**, постановка через `ON CONFLICT DO UPDATE`; при уже идущем `running` новая заявка не перезаписывает прогон). Одноразовая выравнивающая миграция по старым данным — **`V43`**.
- **Таблицы `analysis_recommendation` и `analysis_sizing_delta`:** раньше дублировали детали прогона; приложение на них не опирается; с **`V44`** в схеме их нет (история миграций **`V35`**, **`V38`**, **`V39`**, **`V41`**, **`V42`** остаётся в Flyway, но актуальная БД после `V44` этих объектов не содержит).

```mermaid
flowchart TB
  subgraph queue [Очередь и прогон]
    AR[analysis_run]
    AR --> W[воркер: расчёт]
  end
  subgraph truth [Чтение для UI]
    RAS[resource_analysis_snapshot<br/>UNIQUE collect_target_id]
    RASR[resource_analysis_snapshot_rule<br/>FIRED / WINNER]
    RAS --> RASR
  end
  W --> RAS
```

### 7) Индексы (что важно знать)

В миграциях `V3__pods_collect_targets.sql` и `V4__configs_metrics_collector.sql` заданы индексы для типовых запросов:

- `metrics`:
  - `idx_metrics_target_metric_date (collect_target_id, metric_id, metric_date)`
  - `idx_metrics_target_date_desc (collect_target_id, metric_date DESC)`
- `app_metrics`:
  - `idx_app_metrics_analytics (activity_date, metric_id, product_id, environment_id)`
  - `idx_app_metrics_login_by_range (...) WHERE login != ''`
- `collector_run_log`:
  - `idx_collector_run_log_started_at (started_at)`
  - колонка `claimed_at` (nullable): задаётся в DDL `V4__configs_metrics_collector.sql`, заполняется при переходе в `running`; по ней воркер может автоматически помечать слишком долгие `running` как `failed` (см. `RUNBOOK.md`).
- Дополнительно **`V46__performance_indexes.sql`**: индекс `virtual_machine (product_environment_id)`; `okd_pod (container_id, id DESC)`; частичный `collect_target (container_id)` для `infra_type = 'okd_container'`; составной `collector_run_log (task_type, status, started_at)` для захвата очереди; частичный `collector_run_log (claimed_at)` для reclaim зависших `running`.

### 8) Что обычно ломают и как себя проверить

- **Поменяли `collect_target`**: проверьте, что CHECK `collect_target_infra_matches_ref` всё ещё верный; при каскадном удалении цели удалится и снэпшот (`resource_analysis_snapshot.collect_target_id` → `ON DELETE CASCADE`).
- **Поменяли PK/уникальности**: проверьте upsert в `metrics` (в коде и в тестах).
- **Добавили метрику в каталог**: проверьте, что шаблон `default_request_template` валиден, и что UI/тесты не падают.
- **Меняли логику снэпшота**: помните про UNIQUE на `collect_target_id` и про частичный UNIQUE на `(snapshot_id, axis)` для `WINNER`; для `FIRED` обязателен `competition_rank`.
- **`analysis_run`**: на непустой `collect_target_id` в БД не больше **одной** строки (частичный уникальный индекс, миграция **`V45`**; постановка в очередь — `INSERT … ON CONFLICT DO UPDATE`). Детали сработавших правил и сайзинг смотрите в `resource_analysis_snapshot*`.


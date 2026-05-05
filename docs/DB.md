## База данных (PostgreSQL): схема и правила

Навигация: `INDEX.md`

Если вы впервые в проекте, сначала пробегитесь по `GLOSSARY.md`, чтобы термины совпали с тем, что написано ниже.

### 1) Где “источник истины”

- **Схема и справочники (DDL + сиды каталога/правил)** — Flyway: `src/main/resources/db/migration/` — стартовая цепочка **`V1__core_tables.sql` … `V7__seed_rules_metric_coeff.sql`**, затем **`V8__infra_csv_import_function.sql`** (функция PostgreSQL `infra_apply_csv_import(jsonb)` для импорта инфраструктуры из CSV через API). Уже применённые версии в `flyway_schema_history` **не переписывают**; смена порядка или содержимого накатанных файлов ломает валидацию — нужна новая БД или осознанный `repair`/baseline по политике команды.
- **Демо-данные для локального compose** — `scripts/fill_data.sql` (выполняется Spring’ом после Flyway в профиле `docker`, см. `docker-compose.dev.yml` и `application-docker.yml`).
- **Тестовые объекты и ряды `metrics`** — `src/test/resources/fill_data_tests.sql` (только интеграционные тесты).

Порядок действий при изменении БД — в **`CONTRIBUTING.md` §2**.

В dev (docker compose) при **первом** запуске Postgres получает пустой каталог данных в томе; при старте приложения выполняется Flyway, затем при необходимости — `fill_data.sql`. Повторные `up --build` **сохраняют том** — см. **`LOCAL_RUN.md` §2.1** (обновление образов при уже существующей БД).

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

### 8) Что обычно ломают и как себя проверить

- **Поменяли `collect_target`**: проверьте, что CHECK `collect_target_infra_matches_ref` всё ещё верный.
- **Поменяли PK/уникальности**: проверьте upsert в `metrics` (в коде и в тестах).
- **Добавили метрику в каталог**: проверьте, что шаблон `default_request_template` валиден, и что UI/тесты не падают.


## Модель данных (PostgreSQL)

Навигация: `INDEX.md`

Этот документ — “человеческое” описание сущностей и связей.

- **Источник истины по таблицам/ключам и справочникам**: миграции Flyway `src/main/resources/db/migration/V*.sql`
- **Демо-объекты (локально)**: `scripts/fill_data.sql` (после Flyway в docker compose)

### 1) Основные сущности

- **`product`**: продукт/система.
- **`environment`**: контур (`dev/test/prod`).
- **`product_environment`**: пара (product + environment). Здесь живут параметры уровня контура, например `keycloak_realm`.
- **`container`**: “сервис” (мониторимая единица). Важно: у сервиса **нет** `environment_id` — привязка к контуру получается через инфраструктурные связи.
- **`metric_catalog`**: каталог метрик (код/единицы/infra_type/агрегация/шаблон запроса).
- **`*_collect_config`**: настройки “метрика включена/выключена” и override шаблона на конкретном объекте.
- **`collect_target`**: цель сбора для записи в `metrics` (container/vm/okd).
- **`metrics`**: точки метрик.
- **`recommendation_rule`**: правила рекомендаций (формулы).

### 2) ER-диаграмма (высокий уровень)

```mermaid
erDiagram
  product ||--o{ product_environment : product_id
  environment ||--o{ product_environment : environment_id
  product ||--o{ container : product_id
  product_environment ||--o| okd : product_environment_id
  product_environment ||--o{ virtual_machine : product_environment_id
  okd ||--o{ okd_pod : okd_id
  okd_pod }|--|| container : container_id
  metric_catalog ||--o{ collect_target : used_for
  collect_target ||--o{ metrics : collect_target_id
  metric_catalog ||--o{ metrics : metric_id
```

Примечание: это “контурная” схема. Детали ключей/ограничений — в `SPECIFICATION.md` и в миграциях Flyway `V1__…`–`V8__…` (`db/migration/`).

### 3) Словарик (как читать названия)

- В API “сервис” = таблица **`container`**
- “контур” = таблица **`environment`**
- “продукт в контуре” = таблица **`product_environment`**

### 4) Мини‑словарь таблиц (что за что отвечает)

| Таблица | Зачем нужна |
|---|---|
| `product`, `environment`, `product_environment` | справочники и привязка продукт↔контур |
| `okd`, `virtual_machine`, `okd_pod` | инфраструктура, привязки сервисов к OKD/VM контексту |
| `metric_catalog` | каталог метрик и шаблоны запросов |
| `*_collect_config` | включение/выключение метрик и override шаблонов на конкретных объектах |
| `collect_target`, `metrics` | цели сбора и точки метрик |
| `recommendation_rule` | формульные правила рекомендаций; колонка `methodology_code` — код из METHODOLOGY.v2 / `PROMETHEUS_RULES.yaml` (например `R-VM-CPU-UP-01`). Правила считаются по **суточным** рядам в `metrics`, поэтому совпадение с подневными интервалами `for:` в YAML приближённое; SLO/HPA в модели не хранятся. |

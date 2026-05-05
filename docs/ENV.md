## Переменные окружения (env): что откуда берётся и почему “не подхватилось”

Главная идея: приложение читает настройки из **env-переменных**. В разных режимах (Docker Compose / тесты Testcontainers) источники отличаются.

**Целевой контур эксплуатации:** внутренняя корпоративная сеть и отдельные стенды **dev / test / prod** — см. **`CONTOURS.md`** (что обязано различаться между контурами и чем это не заменяет).

### 1) Docker Compose (dev): порядок приоритета

Файл `docker-compose.dev.yml` задаёт:
- **env_file** (в таком порядке):
  1) `.env` (опционально)
  2) `.env.external` (опционально)
- **environment** (переменные, заданные прямо в compose) имеют приоритет выше `env_file`.

То есть по факту приоритет такой (снизу вверх — “сильнее”):

1) значения по умолчанию из `application.yml`  
2) `.env`  
3) `.env.external`  
4) `docker-compose.dev.yml: environment:` (самый высокий приоритет)

### 2) Какие env реально используются backend-ом

#### Подключение к Postgres

| Переменная | Где используется | Пример |
|---|---|---|
| `POSTGRES_HOST` | `spring.datasource.url` | `postgres` (в docker) / `localhost` (на хосте) |
| `POSTGRES_PORT` | `spring.datasource.url` | `5432` |
| `POSTGRES_DB` | `spring.datasource.url` | `infra_advisor` |
| `POSTGRES_USER` | `spring.datasource.username` | `metrics` |
| `POSTGRES_PASS` | `spring.datasource.password` | `metrics` |

#### Prometheus / VictoriaMetrics

| Переменная | Где используется | Зачем |
|---|---|---|
| `PROM_URL` | `metrics.prom-url` | адрес Prometheus API |

Важно: в Docker контейнере `localhost` — это **контейнер**, а не Windows-хост.  
Если Prometheus на вашей машине — используйте `http://host.docker.internal:9090`.

#### Keycloak

| Переменная | Где используется |
|---|---|
| `KEYCLOAK_URL` | `metrics.keycloak-url` |
| `KEYCLOAK_PASSWORD` | `metrics.keycloak-password` |
| `KEYCLOAK_USERNAME` | `metrics.keycloak-username` |
| `KEYCLOAK_CLIENT_ID` | `metrics.keycloak-client-id` |
| `KEYCLOAK_CLIENT_SECRET` | `metrics.keycloak-client-secret` |

#### Прочее

| Переменная | Где используется | По умолчанию |
|---|---|---|
| `NODE_EXPORTER_PORT` | `metrics.node-exporter-port` | `9100` |
| (удалено) `MEMORY_COEFF` | — | Масштаб/делитель задаётся в **каталоге метрик**: поле `metric_coeff` (целое ≥ 1, по умолчанию 1), отдельно для каждой метрики. |

#### Базовая защита (Basic Auth) — для внутренних стендов

| Переменная | Где используется | Зачем |
|---|---|---|
| `INFRA_ADVISOR_BASIC_AUTH_ENABLED` | `infra-advisor.security.basic.enabled` | включает/выключает Basic Auth |
| `INFRA_ADVISOR_BASIC_AUTH_USERNAME` | `infra-advisor.security.basic.username` | логин |
| `INFRA_ADVISOR_BASIC_AUTH_PASSWORD` | `infra-advisor.security.basic.password` | пароль |

#### Actuator и scrape метрик приложения (Micrometer → Prometheus)

- Эндпоинт метрик в формате Prometheus: **`http://<хост>:8080/actuator/prometheus`** (порт см. `server.port`).
- **`/actuator/health`** и **`/actuator/info`** при включённой Basic Auth **не** требуют логина (удобно для проб и оркестраторов).
- **`/actuator/prometheus`** при **`INFRA_ADVISOR_BASIC_AUTH_ENABLED=true`** доступен **только с Basic Auth** с теми же **`INFRA_ADVISOR_BASIC_AUTH_USERNAME`** / **`INFRA_ADVISOR_BASIC_AUTH_PASSWORD`**, что и остальной API — иначе Prometheus получит `401` и scrape не заработает. Если нужен scrape без пароля на изолированном стенде — отключите Basic Auth для этого деплоя.

#### Фоновый сборщик (`CollectorRunWorker`)

Свойства в `application.yml` — ветка `collector.run-worker`. В Docker/стенде их удобно задавать через **те же имена в UPPER_SNAKE_CASE** (Spring подхватывает как env):

| Переменная | Смысл | По умолчанию (если не задано) |
|---|---|---|
| `COLLECTOR_RUN_WORKER_ENABLED` | Включить/выключить воркер очереди `collector_run_log` | `true` |
| `COLLECTOR_RUN_WORKER_TICK_DELAY_MS` | Пауза между тиками планировщика (мс) | `2000` |
| `COLLECTOR_RUN_WORKER_THREADS` | Пул потоков для параллельных загрузок метрик | `4` |
| `COLLECTOR_RUN_WORKER_QUEUE_CAPACITY` | Очередь задач внутри пула | `2000` |
| `COLLECTOR_RUN_WORKER_STALE_RECLAIM_MINUTES` | Через сколько минут после `claimed_at` сбрасывать «зависший» `running` в `failed` (`0` = не сбрасывать) | `90` |
| `COLLECTOR_RUN_WORKER_MAX_CONCURRENT_METRIC_LOADS` | Семафор: максимум одновременных HTTP-запросов к Prometheus из воркера (поверх пула потоков). `0` — взять правило по умолчанию из кода (`min(threads, 8)` и т.п., см. `CollectorRunWorkerProperties`) | `0` |

В **интеграционных тестах** воркер обычно выключен (`collector.run-worker.enabled=false` в `PostgresIntegrationTestBase`), чтобы не мешать сценариям.

#### Flyway (миграции схемы)

| Переменная | Смысл |
|---|---|
| `SPRING_FLYWAY_ENABLED` | Включить Flyway при старте приложения (по умолчанию в `application.yml` — **включён**). В `docker-compose.dev.yml` схему и справочники накатывает приложение; отключайте только осознанно. |

### 3) Почему “не подхватилось PROM_URL”

Самые частые причины:

1) Вы положили значение в `.env.external`, но оно **перезатирается** тем, что стоит в `docker-compose.dev.yml: environment:`.  
   (У нас для `PROM_URL/KEYCLOAK_URL` так не сделано — значения берутся из `.env.external` или дефолтов `application.yml`.)

2) Вы указали `PROM_URL=http://localhost:9090` — и это работает на хосте, но **не работает внутри контейнера**.  
   В docker используйте `host.docker.internal`.

3) Вы изменили `.env.external`, но контейнер уже запущен.  
   Нужно перезапустить:

```bash
docker compose -f docker-compose.dev.yml up -d
```

### 4) Testcontainers (интеграционные тесты): какие env учитываются

Интеграционные тесты поднимают **свой** Postgres в контейнере и подменяют datasource через `@DynamicPropertySource`.

Значит:
- `POSTGRES_*` из ваших `.env*` **не влияют** на тесты.
- `PROM_URL/KEYCLOAK_URL` обычно **не нужны** для IT (внешние вызовы там мокают/стабят), но если какой-то тест ходит наружу — он может зависеть от этих переменных.

Если нужно точно понять, что подменяется в тестах — смотрите:
- `src/test/java/.../PostgresIntegrationTestBase.java`


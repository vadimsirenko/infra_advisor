## Как запустить проект локально (для чайников)

Этот файл — шпаргалка “что нажать”, чтобы:
- поднять UI+API+PostgreSQL в Docker,
- понять, где что открывается,
- запустить тесты.

### 1) Что нужно установить

- **Docker Desktop** (и чтобы он был запущен).
- **Java 17** (для сборки JAR и запуска тестов).
- **Node.js** (для UI E2E тестов; версия у вас уже стоит, если `node -v` работает).

### 2) Запуск всего через Docker Compose (самый простой способ)

Важно: backend-образ копирует **уже собранный** `target/*-exec.jar`. Без `mvn clean package` в JAR может не попасть новая миграция (например `V8__…`), и Flyway остановится на прежней версии схемы.

В корне проекта:

```bash
./mvnw.cmd -q clean package -DskipTests
docker compose -f docker-compose.dev.yml up -d --build
```

На Linux/macOS вместо `mvnw.cmd` используйте `./mvnw`.

Что происходит:
- **Первый запуск:** в томе появляется новая БД `infra_advisor` (имя из `POSTGRES_DB` в `docker-compose.dev.yml`).
- **Повторный запуск** (том уже есть): Postgres поднимается **с теми же данными**, что были в прошлый раз.
- `app` (профиль `docker`) при старте накатывает **Flyway** из `src/main/resources/db/migration/`.
- Демо-данные (продукты/OKD/VM/контейнеры) **не** создаются автоматически — инициализацию делаем вручную через импорт.
- `app` ждёт БД и становится “готов” по `/actuator/health`.
- `ui` стартует только когда `app` здоров.

### 2.1) Обновить Docker, когда база уже есть (том не трогаем)

Нужно подтянуть новый код/JAR и пересобрать контейнеры, **не удаляя** том Postgres:

```bash
./mvnw.cmd -q clean package -DskipTests
docker compose -f docker-compose.dev.yml up -d --build
```

Флаг `--build` пересобирает образы `app` и `ui`; **`-v` не указывайте** — иначе удалится том `infra_advisor_pgdata_dev` вместе с данными.

После старта `app` Flyway применит только **ещё не накатанные** миграции (например `V8__…`, если в репозитории они появились после вашей текущей версии в `flyway_schema_history`).

**Если приложение после `git pull` не поднимается** с ошибкой Flyway (несовпадение checksum, «resolved migrations not applied» и т.п.) — в репозитории изменили уже **применённые у вас** файлы миграций или разбили цепочку. Для **локального dev** проще всего один раз сбросить том:

```bash
docker compose -f docker-compose.dev.yml down -v
./mvnw.cmd -q clean package -DskipTests
docker compose -f docker-compose.dev.yml up -d --build
```

На стендах с ценными данными вместо `down -v` нужна политика команды: `flyway repair`, baseline или отдельный SQL-апгрейд — см. **`DB.md`**.

### 3) Куда открывать в браузере

- **UI**: `http://127.0.0.1:4200`
- **API**: `http://127.0.0.1:8080`
- **Swagger**: `http://127.0.0.1:8080/swagger-ui.html`
- **Health**: `http://127.0.0.1:8080/actuator/health`

### 4) Как остановить и “сбросить всё”

Остановить сервисы:

```bash
docker compose -f docker-compose.dev.yml down
```

### 4.1) Проверить миграции БД “с нуля” (самый безопасный способ)

Иногда нужно убедиться, что вся цепочка Flyway‑миграций накатывается на **пустую** БД с нуля (например после добавления новой `V*__*.sql`).

**Важно:** проверка делается в отдельном docker‑проекте и отдельном томе Postgres, так что ваша “обычная” dev‑БД не затрагивается.

Команды для Windows (PowerShell), в корне проекта:

```bash
./mvnw.cmd -q clean package -DskipTests
docker compose -f docker-compose.dev.check.yml -p infraadvisor_migrations_check up -d --build
```

Проверить, что всё поднялось:

- API health: `http://127.0.0.1:18080/actuator/health`
- UI: `http://127.0.0.1:14200`

Остановить и удалить **только проверочную** БД/том:

```bash
docker compose -f docker-compose.dev.check.yml -p infraadvisor_migrations_check down -v
```

Полный сброс (включая данные Postgres):

```bash
docker compose -f docker-compose.dev.yml down -v
```

Если раньше том Postgres создавался со **старыми** init-скриптами из репозитория, после обновления один раз выполните `down -v`, чтобы не смешивать старую схему с Flyway.

### 5) Важные переменные окружения (простыми словами)

В Docker Compose приложение читает переменные из файлов:
- `.env` (локальные настройки/секреты — этот файл НЕ коммитим)
- `.env.external` (внешние URL/пароли — этот файл НЕ коммитим)

Подробная таблица: `ENV.md`.

### 6) Запуск тестов

#### 6.1. Быстро: только unit-тесты backend (без Docker)

```bash
./mvnw -q test
```

#### 6.2. Полный прогон: unit + integration (*IT, нужен Docker)

```bash
./mvnw -q -DskipITs=false verify
```

#### 6.2. UI E2E (на моках API)

```bash
npm install
npm run test:ui
```

#### 6.3. UI E2E “live” (поднимает Docker Compose сам)

```bash
npm install
npm run test:ui:live
```

Это поднимает окружение через:
- `docker-compose.dev.yml`
- `docker-compose.e2e.yml` (там отключён фоновый воркер, чтобы тесты были стабильнее)

### 7) Частые проблемы

#### «dependency failed to start: container infra_advisor_app_dev is unhealthy» / в логах `app` — Flyway

Типичная строка в логах:

`Migration checksum mismatch for migration version 1`  
(`Applied to database` ≠ `Resolved locally`)

**Почему:** в томе Postgres уже есть таблица `flyway_schema_history` от **старой** цепочки миграций (например один большой `V1__init_schema.sql`), а новый JAR содержит **другие** файлы `V1__…`–`V8__…`. Flyway специально не стартует, чтобы не портить данные.

**Что делать на локальном dev (данные в Docker-Postgres можно потерять):** сбросить том и поднять заново (см. §4 `down -v`), затем снова §2.1:

```bash
docker compose -f docker-compose.dev.yml down -v
./mvnw.cmd -q clean package -DskipTests
docker compose -f docker-compose.dev.yml up -d --build
```

**Если данные в этой БД нужны:** не подходит `down -v`; нужен осознанный перенос/выравнивание истории Flyway и схемы под новую цепочку (см. **`DB.md`**, возможны `flyway repair` / baseline только при согласовании с DBA — «repair» одного checksum **не** превращает старую схему в результат семи новых файлов).

#### “UI контейнер не собирается, npm ругается на сертификат”

В корпоративной сети иногда бывает ошибка вида `UNABLE_TO_VERIFY_LEAF_SIGNATURE`.
В dev compose по умолчанию уже стоит обход (через build-arg `NPM_STRICT_SSL=false`).

Если у вас “обычная” сеть, можно включить строгую проверку:

```bash
set NPM_STRICT_SSL=true
docker compose -f docker-compose.dev.yml up -d --build
```


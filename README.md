# InfraAdvisor

**InfraAdvisor** — «советник» по инфраструктуре: сбор и хранение метрик (PostgreSQL), анализ и **рекомендации по ресурсам** (CPU/RAM/диск и др.) по настраиваемым правилам. Поставляется как **REST API** и простой **веб‑интерфейс** (статика UI).

## Зачем это нужно

- DevOps и эксплуатации: где сервисам тесно и где ресурсы завышены.
- Аналитикам: историческая картина и объяснимые рекомендации.
- Админам: каталог метрик и правила без перекомпиляции.

## Возможности (кратко)

- Каталог метрик с шаблонами (PromQL / Keycloak) и политиками агрегации.
- Загрузка метрик из Prometheus / VictoriaMetrics (`POST /metric/load`) и запись в БД.
- Анализ за период и правила формул (`POST /analyze`, `POST /analyze-resource`).
- UI: дашборд, списки, детализация, настройки, отчёты.

## Документация

Точка входа: `docs/INDEX.md`.

Сборка и выкат через GitLab CI/CD: `docs/GITLAB_CI_CD.md` (файл `.gitlab-ci.yml` в корне). Контуры **dev / test / prod**: `docs/CONTOURS.md`.

## Быстрые команды

```bash
# сборка JAR (нужна для docker compose; после правок в db/migration — лучше clean package)
./mvnw -q clean package -DskipTests

# быстро: unit-тесты (без Docker)
mvn test

# полный прогон: integration (*IT) + verify (нужен Docker)
mvn -DskipITs=false verify
```

Docker Compose и обновление **без** сброса БД: `docs/LOCAL_RUN.md` (§2.1).

## Имя базы данных

По умолчанию в конфигурации используется база **`infra_advisor`** (см. `POSTGRES_DB`, `application.yml`).

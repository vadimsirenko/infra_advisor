# Архитектура (InfraAdvisor)

Навигация: `INDEX.md`

Цель документа: быстро объяснить, **как устроена система** и **как течёт данные**.

## 1) Контекст (C4: Context)

```mermaid
flowchart LR
  U[Пользователь] --> UI[Web UI (статика)]
  UI --> API[Backend API (Spring Boot)]
  API --> DB[(PostgreSQL)]
  API --> PROM[Prometheus / VictoriaMetrics]
  API --> KC[Keycloak (опционально)]
```

## 2) Контейнеры (C4: Container)

```mermaid
flowchart TB
  subgraph DEV["Dev окружение (docker compose)"]
    NGINX[nginx: UI + reverse proxy] --> APP[Spring Boot app]
    APP --> PG[(PostgreSQL)]
  end
  APP --> PROM[Prometheus/VictoriaMetrics]
  APP --> KC[Keycloak]
```

## 3) Компоненты и зоны ответственности

- **UI**: дашборд/детализация/настройки, запросы к API через `/api/*`.
- **Backend API**: CRUD, загрузка метрик, анализ, отчёты.
- **PostgreSQL**: хранение справочников/настроек/точек метрик/правил.
- **Внешние системы**: Prometheus/VictoriaMetrics, Keycloak.

### 3.1) Фоновый `CollectorRunWorker` и несколько реплик API

Очередь `collector_run_log` обрабатывается **в каждом** экземпляре приложения, где включён воркер (`collector.run-worker.enabled=true`). Захват строки «самая старая queued» делается в PostgreSQL с `FOR UPDATE SKIP LOCKED`, поэтому **несколько подов** не возьмут одну и ту же задачу одновременно. Это нормальная топология: горизонтальное масштабирование API = несколько воркеров, конкуренция только на уровне БД.

Если нужен **ровно один** воркер при нескольких репликах — выключите воркер на лишних инстансах (`collector.run-worker.enabled=false`) или введите распределённую блокировку (например ShedLock) отдельной задачей.

## 2) Поток: Prometheus → `metrics` (упрощённо)

- Вход: **`POST /metric/load`**
- Суть: собрать эффективный шаблон запроса (каталог + override), подставить переменные, сходить в Prometheus `query_range`, распарсить ответ и записать точки в БД.

## 3) Поток: анализ → рекомендации (упрощённо)

- Вход: **`POST /analyze`** / **`POST /analyze-resource`**
- Суть: агрегировать метрики за период и применить формульные правила.

## 4) Где это в коде (быстрая навигация)

- контроллеры: `src/main/java/com/metricsapp/controller/*`
- загрузка метрик: `MetricLoadService`, `PrometheusRangeQueryClient`, `PrometheusResponseParser`
- анализ: `AnalysisService`, `FormulaEvaluator`

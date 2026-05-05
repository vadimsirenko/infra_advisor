## REST API (карта)

Навигация: `INDEX.md`

Источник истины по контрактам: Swagger UI `http://127.0.0.1:8080/swagger-ui.html` (в dev).

### 1) Основные сценарии (что делают люди)

- **Загрузка метрик (Prometheus → БД)**: `POST /metric/load`
- **Анализ и рекомендации**:
  - `POST /analyze` — рекомендации по сервисам/контейнерам (вариант со слэшем на конце URL тоже работает — см. `WebConfig`)
  - `POST /analyze-resource` — рекомендации по OKD/VM
- **Плановый сборщик (CronJob)**:
  - `GET /collector/tasks` — получить список задач (что собирать)
  - `POST /collector/run-scheduled` — поставить в очередь **группы** (по одной строке `collector_run_log` на группу, `status=queued`); сбор в фоне (`CollectorRunWorker`)

### 1.1) Мини‑пример (как думать про API)

- **Сначала** загрузили метрики в БД (`/metric/load`)
- **Потом** просим анализ за период (`/analyze`)

### 1.2) Примеры запросов (копипаст)

#### Пример A: загрузить одну метрику Prometheus

```bash
curl -X POST "http://127.0.0.1:8080/metric/load" ^
  -H "Content-Type: application/json" ^
  -d "{\"metric_id\":1,\"collect_target_id\":1,\"from_ts\":\"2026-04-01T00:00:00Z\",\"to_ts\":\"2026-04-02T00:00:00Z\",\"step_sec\":3600}"
```

Что важно:

- `metric_id` — это id из `metric_catalog`
- цель можно задавать как `collect_target_id`, либо как комбинацию `infra_type + (container_id|virtual_machine_id|okd_id)` (см. Swagger)

#### Пример B: получить рекомендации по сервисам за период

```bash
curl -X POST "http://127.0.0.1:8080/analyze" ^
  -H "Content-Type: application/json" ^
  -d "{\"from_ts\":\"2026-04-01T00:00:00Z\",\"to_ts\":\"2026-04-14T00:00:00Z\"}"
```

### 1.3) Типовые ошибки (как их понимать)

- **400**: неверные даты (`to_ts < from_ts`, неверный формат ISO), не хватает обязательных параметров
- **404**: не найден `metric_id`/`service_id`/и т.п.
- **409**: конфликт целостности (например дубль связи OKD↔сервис)

### 2) Настройка и справочники

- **Справочники**: `/dict/*`
- **Продукты**: `/product*`
- **Контуры**: `/environment*`
- **Сервисы (таблица `container`)**: `/service*`
- **OKD / VM / связи**: `/okd*`, `/virtual-machine*`, `/okd-pod*`
- **Каталог метрик**: `/metric-catalog*`
- **Конфиги сбора**: `/collect-config*`
- **Правила рекомендаций**: `/recommendation-rules*`

### 3) Наблюдаемость

- `GET /actuator/health`
- `GET /actuator/info`

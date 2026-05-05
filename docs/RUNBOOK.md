## Runbook (эксплуатация)

Навигация: `INDEX.md`

Этот документ отвечает на вопрос: “что делать, когда оно не работает / как обслуживать”.

Контуры **dev / test / prod** во **внутренней сети** (разные БД и URL Prometheus и т.д.) — см. **`CONTOURS.md`**.

### 1) Health и базовые проверки

- **Health**: `GET /actuator/health`
- **Swagger**: `GET /swagger-ui.html`

Мини‑чеклист:

1) UI открывается (`http://127.0.0.1:4200`)  
2) API отвечает (`http://127.0.0.1:8080/actuator/health`)  
3) Postgres жив (в docker: `pg_isready`)  

### 2) Логи (куда смотреть)

- В dev через docker: `docker compose -f docker-compose.dev.yml logs -f app`
- Для проблем загрузки метрик ищите строки про:
  - `MetricLoadService`
  - HTTP к Prometheus
  - парсинг `response_parse`

### 3) Типовые инциденты

#### 3.1 “Не грузятся метрики”

Частые причины:

- `PROM_URL` указывает на `localhost` (внутри контейнера это **не ваш хост**)
- неверный шаблон `default_request_template` / `request_data` (JSON)
- Prometheus возвращает неожиданный `resultType` или лейблы не совпали с `label_match`

Что сделать:

1) Проверьте `PROM_URL` (см. `ENV.md`)  
2) Запустите одну загрузку вручную через `POST /metric/load` (см. `API.md`)  
3) Если проблема в шаблоне — сравните с `prometheus-templates-catalog.md`

### 3.4 “CronJob ничего не собирает”

Проверьте:

1) `GET /collector/tasks` возвращает непустой список  
2) `PROM_URL` задан корректно (см. `ENV.md`)  
3) в БД включены конфиги `enabled=true` (и они Prometheus)  

#### 3.5 Зависшие `collector_run_log` в статусе `running`

После падения JVM (или долгого зависания) строка может остаться `running` и блокировать понимание очереди.

- **Автоматически:** воркер помечает такие строки `failed`, если с момента `claimed_at` прошло больше минут, чем задано в `collector.run-worker.stale-running-reclaim-minutes` (env: `COLLECTOR_RUN_WORKER_STALE_RECLAIM_MINUTES`, по умолчанию 90). Значение `0` отключает reclaim.
- **Вручную:** при необходимости обновите строку в БД (например в `failed` с пояснением в `error_message`).

#### 3.2 “Рекомендации пустые / ‘нет данных’”

Проверьте:

- что в `metrics` есть точки за нужный период и нужную цель (`collect_target_id`)
- что метрика не выключена в `*_collect_config.enabled=false`
- что `infra_type` правила совпадает с тем, что анализируется

#### 3.3 “401 Unauthorized”

Если включили Basic Auth:

- проверьте `INFRA_ADVISOR_BASIC_AUTH_ENABLED/USERNAME/PASSWORD` (см. `SECRETS.md`)

### 4) Бэкапы (минимальный подход)

Для dev это обычно не нужно, но для стенда:

- делайте бэкап Postgres стандартными средствами (`pg_dump`)
- храните дампы вне контейнера

### 5) OKD CronJob: плановый сбор “догонялкой” за N дней

Идея: CronJob каждый день делает **один** вызов:

- `POST /collector/run-scheduled` с `days` или `from_date`/`to_date`: создаёт по одной записи журнала на **группу** (`status=queued`), сбор в фоне — `CollectorRunWorker`

Вся логика “какие задачи собирать” и “как бежать по дням” находится в API.
Перезапись происходит автоматически, потому что `metrics` хранит 1 строку на день на (цель, метрика).

#### 5.1 Пример CronJob (минимальный)

```yaml
apiVersion: batch/v1
kind: CronJob
metadata:
  name: infra-advisor-scheduled-collector
spec:
  schedule: "15 2 * * *" # каждый день 02:15
  concurrencyPolicy: Forbid
  successfulJobsHistoryLimit: 2
  failedJobsHistoryLimit: 5
  jobTemplate:
    spec:
      activeDeadlineSeconds: 3600
      template:
        spec:
          restartPolicy: Never
          containers:
            - name: collector
              image: alpine:3.20
              command: ["/bin/sh","-lc"]
              env:
                - name: API_BASE
                  value: "http://infra-advisor-app:8080"
                - name: COLLECT_DAYS
                  value: "7"
              args:
                - |
                  apk add --no-cache curl;
                  curl -sf -X POST "$API_BASE/collector/run-scheduled" \
                    -H "Content-Type: application/json" \
                    -d "{\"days\":$COLLECT_DAYS}" >/dev/null
```

#### 5.2 Если включили Basic Auth

Добавьте авторизацию в оба `curl`:

- либо `curl -u "$USER:$PASS" ...`
- либо заголовок `Authorization: Basic ...`

Пароли храните в OKD Secret, не в YAML.


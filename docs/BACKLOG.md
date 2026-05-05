# BACKLOG: план улучшений проекта

Дата обновления: 2026-05-04  
Формат: приоритет **P0–P2**, критерий готовности (DoD), блок **«Отложено»** — сознательно не берём в работу сейчас.

Навигация: `INDEX.md` · контуры dev/test/prod: `CONTOURS.md`

---

## Выполнено (архив)

### P0.1 — Один понятный поток изменений схемы БД

**Закрыто.** Единственный источник правды по схеме и справочникам — **Flyway** (`CONTRIBUTING.md` §2, `DB.md` §1). Скрипты `init.sql` / `init_data.sql` из репозитория убраны; стартовая цепочка — **`V1__core_tables.sql` … `V8__infra_csv_import_function.sql`** в `db/migration/`.

### P1.1 — Внутренняя наблюдаемость (Actuator + scrape в Prometheus)

**Закрыто (первая итерация).** Подключён экспорт Micrometer в Prometheus (`micrometer-registry-prometheus`), в exposure добавлены **`health`**, **`info`**, **`prometheus`**; для `http.server.requests` включена гистограмма (percentiles). При **включённой** Basic Auth эндпоинт **`/actuator/prometheus`** защищён так же, как API (логин/пароль из env — см. `ENV.md`); **`/actuator/health`** и **`/actuator/info`** остаются без авторизации. Готовый дашборд Grafana в репозитории не хранится.

### P2.1 — Разгрузить «толстые» сервисы и упростить доступ к данным (первая итерация)

**Закрыто.** Вынесены узкие компоненты с ясной границей:

- **`MetricPointWriter`** (`service.persistence`) — JDBC-upsert точек в таблицу `metrics`; используется из `MetricLoadService`.
- **`AnalysisMetricsAggregationLoader`** (`service.analysis`) — тяжёлые SQL-выборки агрегатов для `/analyze` и `analyze-resource`; используется из `AnalysisService`.

Публичные URL REST **без изменений**. Регрессии покрывают существующие IT (`AnalysisAggregationIT` и др.) и unit **`MetricPointWriterTest`** на границу записи.

Дальнейшее дробление (`MetricLoadService` discovery/FIND_CONTAINERS, остальной JDBC в анализе) — по мере доработок, без отдельного пункта в бэклоге до новой постановки.

### P2.2 — Ещё разгрузка сервисов + ограничение нагрузки на Prometheus

**Закрыто (итерация).** Вынесены **`CollectConfigOverrideLoader`**, **`OkdContainerDiscoveryService`**, **`AnalysisContextBatchLoader`**, **`CollectorRunErrorLogger`**; **`MetricPointWriter`** переведён на **`JdbcTemplate.batchUpdate`**; в **`MetricLoadService`** — таймер Micrometer `infraadvisor.metric.load` с тегом `outcome`; в **`CollectorRunWorker`** — семафор по `collector.run-worker.max-concurrent-metric-loads` вокруг загрузки метрик. Готовый Grafana-дашборд в репозитории **не** фиксировался — при необходимости оформляется отдельно на стороне стенда.

---

## Отложено (сейчас не делаем)

| Тема | Почему отложено |
|------|------------------|
| **Безопасность: ролевая модель** (роли в API, разграничение по ролям) | По решению команды: внутренний контур, **ролевую модель пока не вводим**. |
| **Эталон prod-выката** (Helm/K8s манифесты, `application-prod.yml` в репо) | Отложено: выкат остаётся на стороне GitLab/платформы без фиксации в репозитории. |
| **Зрелость репозитория** (`LICENSE`, `SECURITY.md`, `CODEOWNERS`) | Отложено: приоритет не на оформлении репо для внешнего мира. |

---

## Как вести файл

- Закрытый пункт: удалить из бэклога или одной строкой вынести в описание релиза / MR.  
- Отложенное «вернуть в работу»: перенести в активный раздел с приоритетом и DoD.

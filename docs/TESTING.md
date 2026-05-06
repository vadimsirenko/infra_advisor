# Тестирование (InfraAdvisor)

Навигация:

- оглавление документации: `INDEX.md`
- локальный запуск: `LOCAL_RUN.md`
- env: `ENV.md`

Этот документ описывает:

- какие уровни тестов есть,
- что именно они проверяют,
- как устроена инфраструктура тестов,
- как запускать тесты локально и в CI.

## 1) Общий подход

Проект использует смесь:

- **Unit tests**: чистая логика без Spring контекста и без БД.
- **Integration tests (IT)**: Spring Boot `@SpringBootTest` + реальная PostgreSQL через **Testcontainers**, с поднятием контекста и вызовами API через `TestRestTemplate`.
- **Mocked integration**: внутри `@SpringBootTest` отдельные внешние зависимости (например HTTP к Prometheus) подменяются `@MockBean`, чтобы тест оставался детерминированным.

Основная цель текущего набора — проверить:

- работоспособность API “сверху вниз” (контроллеры → сервисы → БД),
- корректность парсинга ответов Prometheus,
- базовую “склейку” каталога метрик/целей/правил и отсутствие регрессий в критичных местах.

### 1.1) CI: GitHub Actions и GitLab

- **GitHub**: `.github/workflows/ci.yml` — unit-тесты Maven, интеграционные тесты (Docker + Testcontainers), **UI E2E** (`npm ci`, установка Chromium для Playwright, затем `npm run test:ui`; в `playwright.config.js` Chromium выбирается по `GITHUB_ACTIONS`).
- **GitLab**: корневой `.gitlab-ci.yml` — `maven_unit_tests`, `ui_e2e`, при необходимости `maven_integration_tests` на `main`/тегах; подробности в `GITLAB_CI_CD.md`. Образ Playwright в job `ui_e2e` должен соответствовать версии `@playwright/test` из `package-lock.json`. Требования к модалкам UI — `SPECIFICATION.md` **§7.8**.

## 2) Инфраструктура интеграционных тестов

### 2.1. База данных в тестах

Интеграционные тесты наследуются от `PostgresIntegrationTestBase`:

- Поднимается контейнер PostgreSQL: `postgres:15.7`
- Spring Datasource переопределяется через `@DynamicPropertySource`
- При поднятии Spring-контекста накатывается **Flyway** (`src/main/resources/db/migration/`).
- В `@BeforeAll` для каждого IT-класса: **`Flyway.clean()` + `migrate()`** (общий контейнер PostgreSQL, иначе второй класс получил бы «грязную» БД), затем `src/test/resources/fill_data_tests.sql`.

Файл: `src/test/java/com/infraadvisor/testsupport/PostgresIntegrationTestBase.java`

### 2.2. Инициализация схемы и сидов

- **Flyway** — схема и справочники/каталог (цепочка `V1__…`–`V8__…` в `db/migration/`; далее — `V9__…` и т.д.).
- Демо-скриптов заполнения объектов в docker compose нет: инфраструктуру создаём через импорт.
- **`src/test/resources/fill_data_tests.sql`** — тестовые объекты и ряды `metrics` после Flyway.

### 2.3. Git: `safe.directory` и клон на «чужих» дисках

Если репозиторий лежит на сетевом диске, в WSL с другим владельцем или Cursor/CI ругаются на *dubious ownership*, добавьте каталог в доверенные (один раз на машину или для конкретного пути):

```bash
git config --global --add safe.directory C:/Projects/InfraAdvisor
```

Либо, осознанно для всех путей (удобно на личной dev-машине, на CI обычно не нужно):

```bash
git config --global --add safe.directory '*'
```

Альтернатива — сменить владельца каталога под текущего пользователя (зависит от ОС). Типовые проблемы окружения — в `LOCAL_RUN.md`.

## 3) Набор тестов в репозитории (что покрывается)

### 3.1. API / End-to-end через Spring Boot + Postgres

#### `AnalyzeEndpointIT`

Файл: `src/test/java/com/metricsapp/AnalyzeEndpointIT.java`

- **Что проверяет**: что эндпоинт `POST /analyze` отвечает 2xx и возвращает список результатов для `infra_type=okd_container`.
- **Глубина**: поднимается весь контекст, используется реальная БД с seed, вызов по HTTP.
- **Глубина**: для контейнера `bff` из `fill_data_tests.sql` проверяется срабатывание правила «OKD: высокая утилизация CPU / лимит» (формула `CPU_LIMITS > 0 and CPU_USAGE / CPU_LIMITS > 0.85`) — без дублирования полного матричного покрытия `RecommendationRulesIT`.

Таблица проверок:


| Класс               | Метод                                            | Что тестируется                                                                                                                              |
| ------------------- | ------------------------------------------------ | -------------------------------------------------------------------------------------------------------------------------------------------- |
| `AnalyzeEndpointIT` | `analyzeReturnsRecommendationsForOkdContainer()` | `POST /analyze` 2xx; структура результатов `okd_container`; у `service_code=bff` в ответе есть ожидаемое `rule_name` и `formula` правила высокой утилизации CPU |


#### `AnalysisAggregationIT`

Файл: `src/test/java/com/metricsapp/AnalysisAggregationIT.java`

- **Что проверяет**: агрегацию метрик в анализе по `metric_catalog.aggregation` (`max/min/avg/last`) на окне дат (одна точка в день), а также:
  - исключение метрик при `*_collect_config.enabled=false`
  - поведение при отсутствии метрики в окне (правило не срабатывает из-за `Metric not available`)

#### `AnalysisWindowAggregationSemanticsTest`

Файл: `src/test/java/com/metricsapp/service/AnalysisWindowAggregationSemanticsTest.java`

- **Что проверяет**: чистую семантику свёртки всех точек окна в одно число (как в SQL `AnalysisService`), без Spring и без БД: `max` / `min` / `avg` / `last` (по `ts`), fallback для пустой и неизвестной политики.
- **Зачем**: в `metrics` из-за PK одна строка на день на метрику — IT не может положить несколько физических точек за сутки; unit-тест явно фиксирует контракт «несколько измерений в окне», если схема или источник данных изменятся.

#### `FiltersCombinationsIT`

Файл: `src/test/java/com/metricsapp/FiltersCombinationsIT.java`

- **Что проверяет**: что все “UI-используемые” фильтры и комбинации query-параметров продолжают работать (контракт совместимости).
- **Зачем**: в приложении активно используются:
  - альтернативные имена параметров (`productId` vs `product_id`, `fromTs` vs `from_ts`),
  - пустые значения (`environment_id=`), которые не должны давать 400,
  - разные комбинации параметров, где один фильтр должен иметь приоритет над другим (например, `collect_target_id` над `service_id` в `/metric`).

Покрываемые фильтры/комбинации:

- `/service`
  - `productId` + `environmentId`
  - `product_id` + `environment_id`
  - пустые значения: `product_id=&environment_id=&infra_type=`
- `/okd`
  - `product_id` + `environment_id`
  - `productId` + `environmentId`
- `/product-env-config`
  - `product_id` / `environment_id` по отдельности и вместе
  - `limit`
- `/collect-target/resolve`
  - `infra_type=okd` + `okd_id`
  - `infraType=vm` + `virtualMachineId`
- `/metric`
  - `collect_target_id` + `metric_id` + `from_ts` + `to_ts` + paging
  - `serviceId` + `metricId` + `fromTs` + `toTs` + paging
  - одновременно `service_id` и `collect_target_id` → **приоритет `collect_target_id`**
- `/service/{id}/metrics`
  - `catalogInfraType` (сравнение `null` vs `okd_container`)
- `/virtual-machine`
  - `product_id` + `environment_id` и вариант `productId` + `environmentId`
- `/collect-config`
  - `service_id` / `serviceId` + `limit`
- `/service`
  - `infra_type=keycloak` (ветка самопроверки UI)
- `/dict/handler-types`, `/dict/aggregation-policies`, `/dict/infra-types`
  - массивы справочников для страниц настроек
- `/metric-catalog/`
  - `limit` (узкий vs широкий список)
- `/recommendation-rules`
  - список правил с полями `name`, `infra_type` (в JSON — snake_case, как в `application.yml`)

#### `MetricTemplateResolveIT`

Файл: `src/test/java/com/metricsapp/MetricTemplateResolveIT.java`

- **Что проверяет**: `MetricLoadService.resolvePrometheus()`:
  - подстановку `{namespace}/{container}` (okd_container)
  - сборку `{hostname}:{node-exporter-port}` (vm)
  - merge override из `*_collect_config.request_data` поверх каталога (JsonMerge)

#### `OkdContainersConfigIT`

Файл: `src/test/java/com/metricsapp/OkdContainersConfigIT.java`

- **Что проверяет**:
  - `/service/` возвращает записи, среди которых встречается `infra_type=okd_container`
  - `/service/{id}/metrics?catalog_infra_type=okd_container` содержит метрику `CPU_USAGE`
- **Зачем**: защита от регрессий в выдаче “контейнерных” сервисов и фильтрации каталога метрик.

Таблица проверок:


| Класс                   | Метод                                            | Что тестируется                                                                                                                            |
| ----------------------- | ------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------ |
| `OkdContainersConfigIT` | `servicesEndpointReturnsOkdContainerInfraType()` | `/service/` возвращает записи и среди них есть `infra_type=okd_container` (проверка выдачи/фильтрации, пустые query-параметры не дают 400) |
| `OkdContainersConfigIT` | `serviceMetricsEndpointFiltersByOkdContainer()`  | `/service/{id}/metrics?catalog_infra_type=okd_container` содержит метрику `CPU_USAGE` (фильтрация каталога)                                |


#### `DictEndpointsIT`

Файл: `src/test/java/com/metricsapp/DictEndpointsIT.java`

- **Что проверяет**: базовую работоспособность справочников:
  - `/dict/infra-types` содержит `okd_container`
  - `/dict/handler-types` содержит `prometheus`
  - `/report/metric-probe` отвечает 2xx и возвращает строки

Таблица проверок:


| Класс             | Метод                              | Что тестируется                                         |
| ----------------- | ---------------------------------- | ------------------------------------------------------- |
| `DictEndpointsIT` | `infraTypesContainOkdContainer()`  | `/dict/infra-types` содержит запись `okd_container`     |
| `DictEndpointsIT` | `handlerTypesContainPrometheus()`  | `/dict/handler-types` содержит `prometheus`             |
| `DictEndpointsIT` | `metricProbeReportEndpointWorks()` | `/report/metric-probe` отвечает 2xx и возвращает строки |


### 3.2. Сбор метрик (интеграционный тест с моками внешних вызовов)

#### `MetricLoadIT`

Файл: `src/test/java/com/metricsapp/MetricLoadIT.java`

- **Что проверяет**: что `POST /metric/load` приводит к записи точек в таблицу `metrics`.
- **Как устроен**:
  - Поднимается Spring контекст + Postgres из Testcontainers.
  - `PrometheusRangeQueryClient` подменяется через `@MockBean`.
  - Мок возвращает детерминированный JSON Prometheus matrix с двумя точками.
  - Тест проверяет `pointsWritten` и факт наличия строк в `metrics`.
- **Глубина**: проверяется полный путь “контроллер → сервис загрузки → upsert в БД”, но без реального HTTP.

Таблица проверок:


| Класс          | Метод                            | Что тестируется                                                                                             |
| -------------- | -------------------------------- | ----------------------------------------------------------------------------------------------------------- |
| `MetricLoadIT` | `postMetricLoadPersistsPoints()` | `POST /metric/load` пишет точки в `metrics` и возвращает `pointsWritten`; внешний HTTP к Prometheus замокан |

#### `MetricTemplateResolveIT`

Файл: `src/test/java/com/metricsapp/MetricTemplateResolveIT.java`

- **Что проверяет**: только путь **`MetricLoadService.resolvePrometheus`** (слияние каталога + `*_collect_config`, подстановка `{namespace}` / `{container}` / `{hostname}` / порт exporter), **без** HTTP к Prometheus и **без** записи в `metrics`.
- **Зачем**: закрывает риск «сломали шаблоны или merge — а `/metric/load` моками этого не видно».

Таблица проверок:

| Класс                     | Метод                                         | Что тестируется                                                                 |
| ------------------------- | --------------------------------------------- | ------------------------------------------------------------------------------- |
| `MetricTemplateResolveIT` | `resolveOkdContainerSubstitutesNamespaceAndContainer()` | В итоговом PromQL есть namespace из OKD и `container="bff"`, нет сырых `{namespace}` / `{container}` |
| `MetricTemplateResolveIT` | `resolveOkdContainerByInfraTypeAndIds()`                | Тот же результат через `infra_type` + `container_id` + `okd_id` без `collect_target_id`              |
| `MetricTemplateResolveIT` | `resolveVmByInfraTypeAndVirtualMachineId()`             | VM через `infra_type` + `virtual_machine_id` без `collect_target_id`                                 |
| `MetricTemplateResolveIT` | `resolveOkdNamespaceByInfraTypeAndOkdId()`              | Метрика уровня OKD (`NS_QUOTA_MEM_HARD`): подстановка `{namespace}` по `infra_type` + `okd_id`       |
| `MetricTemplateResolveIT` | `resolveVmSubstitutesHostnameAndExporterPort()`       | Для VM в query есть `host:9100`, нет плейсхолдеров `{hostname}` / `{node-exporter-port}`              |
| `MetricTemplateResolveIT` | `resolveMergesContainerCollectConfigOverride()`       | `request_data` в `container_collect_config` перекрывает `query` из каталога; после теста значение откатывается |


#### `FindContainersDiscoveryIT`

Файл: `src/test/java/com/metricsapp/FindContainersDiscoveryIT.java`

- **Что проверяет**: спец-метрика `FIND_CONTAINERS` (discovery):
  - создание `container` по новым `container`-лейблам из Prometheus ответа
  - создание/поддержка связки `okd_pod` и обновление `okd_pod.replic_count`
  - создание `collect_target` для `okd_container`
  - игнорирование тех. контейнера `POD`
  - повторный запуск обновляет `replic_count` без дублей `okd_pod`

Таблица проверок:


| Класс                       | Метод                                                    | Что тестируется                                                                                                     |
| --------------------------- | -------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------- |
| `FindContainersDiscoveryIT` | `findContainersCreatesAndUpdatesContainersAndReplicas()` | Discovery end-to-end через `/metric/load` + мок Prometheus ответа; проверка create/update объектов и `replic_count` |


#### `CollectorRunWorkerIT`

Файл: `src/test/java/com/metricsapp/service/CollectorRunWorkerIT.java`

- **Что проверяет**: обработку очереди сборщика (`collector_run_log`) воркером `CollectorRunWorker`:
  - claim `queued` → `running`
  - выполнение задач (с mocked `MetricLoadService`)
  - запись ошибок в `collector_run_errors` без падения всего run

Таблица проверок:


| Класс                  | Метод                                    | Что тестируется                                                                                                           |
| ---------------------- | ---------------------------------------- | ------------------------------------------------------------------------------------------------------------------------- |
| `CollectorRunWorkerIT` | `processRunWritesSuccessAndCounts()`     | `queued` run обрабатывается и становится `success`; `service_metrics_count` увеличивается                                 |
| `CollectorRunWorkerIT` | `processRunCapturesErrorsButContinues()` | Ошибка в одной задаче пишется в `collector_run_errors`, run остаётся `success`                                            |
| `CollectorRunWorkerIT` | `claimNextRunIdIsSkipLockedSafe()`       | Два параллельных вызова `claimNextRunId()` возвращают разные id (защита от двойного claim через `FOR UPDATE SKIP LOCKED`) |


#### `ApiValidationIT`

Файл: `src/test/java/com/metricsapp/ApiValidationIT.java`

- **Что проверяет**: негативные контракты API (валидация, коды **400** / **404** / **409**), а также частичный **PUT** правила рекомендаций (только поле `name` с откатом строки в БД).

Таблица проверок:

| Класс             | Метод                                      | Что тестируется                                                                 |
| ----------------- | ------------------------------------------ | ------------------------------------------------------------------------------- |
| `ApiValidationIT` | `metricLoadRejectsBadDateRange()`          | `/metric/load` — 400 при `to_ts < from_ts` или неверном ISO                     |
| `ApiValidationIT` | `analyzeResourceRejectsUnsupportedInfra()` | `/analyze-resource` — 400 для неподдерживаемого `infra_type`                    |
| `ApiValidationIT` | `serviceCrudReturns404OnMissing()`         | CRUD сервиса — 404 по отсутствующему id                                         |
| `ApiValidationIT` | `metricListRejectsMissingDates()`          | `/metric` — 400 без обязательных `from_ts` / `to_ts`                            |
| `ApiValidationIT` | `recommendationRulesPartialPutUpdatesName()` | `PUT /recommendation-rules/{id}` — частичное обновление `name`, затем откат в БД |
| `ApiValidationIT` | `createOkdReturns409WhenOkdAlreadyExists()` | `POST /okd` — **409**, если для пары продукт+контур OKD уже задан namespace (SNP dev) |
| `ApiValidationIT` | `createOkdPodReturns409OnDuplicatePair()` | `POST /okd-pod` — **409** при повторной паре `okd_id` + `service_id` (bff на dev)   |
| `ApiValidationIT` | `patchOkdPodReturns409WhenTargetOkdAlreadyHasSameService()` | `PATCH /okd-pod` — **409** при переносе на OKD, где сервис уже привязан |
| `ApiValidationIT` | `metricLoadReturns404WhenMetricMissing()` | `POST /metric/load` — **404** при несуществующем `metric_id` |
| `ApiValidationIT` | `getProductReturns404WhenMissing()` и др. | **404** для `/product`, `/environment`, `/metric-catalog`, `PUT /recommendation-rules` |

#### `PecSyncOkdPodsIT`

Файл: `src/test/java/com/metricsapp/PecSyncOkdPodsIT.java`

- **Что проверяет**: что **`PUT /product-env-config/{id}`** с телом `okd` (включая `pods` с `service_id`) вызывает синхронизацию `okd_pod` так же, как при POST: для PEC **SNP + test** в сиде добавляется связь `svc-b` → OKD, затем в `finally` строка удаляется из `okd_pod`, чтобы не портить общий seed.

### 3.3. Unit tests: парсинг и логика

#### `PrometheusResponseParserTest`

Файл: `src/test/java/com/metricsapp/PrometheusResponseParserTest.java`

- **Что проверяет**: `PrometheusResponseParser.parse()`:
  - фильтрация серий по `label_match`
  - редукция по timestamp (`per_timestamp_reduce=max`)
  - поведение при отсутствии совпадений (пустой результат)
- **Глубина**: чистая unit-логика (без Spring/БД).

Таблица проверок:


| Класс                          | Метод                            | Что тестируется                                                                           |
| ------------------------------ | -------------------------------- | ----------------------------------------------------------------------------------------- |
| `PrometheusResponseParserTest` | `matrixLabelMatchAndMaxReduce()` | `label_match` + `per_timestamp_reduce=max` (несколько серий на одном ts → выбирается max) |
| `PrometheusResponseParserTest` | `emptyWhenNoMatch()`             | Пустой результат при отсутствии совпадений по `label_match`                               |


#### `FormulaEvaluatorTest`

Файл: `src/test/java/com/metricsapp/service/FormulaEvaluatorTest.java`

- **Что проверяет**: контракт `FormulaEvaluator` (операторы, функции и ошибки).

#### `JsonMergeTest`

Файл: `src/test/java/com/metricsapp/util/JsonMergeTest.java`

- **Что проверяет**: корректность `JsonMerge.deepMerge()` и рекурсивной замены плейсхолдеров в JSON.

#### `CollectorProbeServiceWireMockTest`

Файл: `src/test/java/com/metricsapp/service/CollectorProbeServiceWireMockTest.java`

- **Что проверяет**: `CollectorProbeService.runProbe()` против **WireMock** (реальный `HttpClient`, без Spring): Prometheus `GET /api/v1/query_range` (успех и 503), Keycloak цепочка `POST …/token` + `GET` Admin API с `Authorization: Bearer`, отказ токена (401).
- **Зависимость**: `org.wiremock:wiremock-standalone` (тестовый scope) — в отличие от артефакта `wiremock`, включает Jetty.

#### `MetricCatalogResponseParseIT`

Файл: `src/test/java/com/metricsapp/MetricCatalogResponseParseIT.java`

- **Что проверяет**: “все метрики Prometheus в каталоге парсятся”:
  - берёт все `metric_catalog` с `handler_type=prometheus`
  - для каждой метрики строит синтетический matrix-body под `response_parse` (`series.mode`, `label_match`)
  - прогоняет `PrometheusResponseParser.parse()`

Таблица проверок:


| Класс                          | Метод                                             | Что тестируется                                                                                                                     |
| ------------------------------ | ------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------- |
| `MetricCatalogResponseParseIT` | `allPrometheusMetricsHaveParsableResponseParse()` | Любая новая Prometheus-метрика в `metric_catalog` автоматически должна быть парсибельна (тест падает при некорректной конфигурации) |


#### `AnalysisServiceRuleInfraTest`

Файл: `src/test/java/com/metricsapp/service/AnalysisServiceRuleInfraTest.java`

- **Что проверяет**: локальную функцию сопоставления `infra_type` правила и объекта (`ruleInfraMatchesService`), включая случай совместимости `okd` → `okd_container`.
- **Зачем**: защита от регрессии, когда правила не срабатывают из-за несоответствия `infra_type`.

Таблица проверок:


| Класс                          | Метод                                                | Что тестируется                                        |
| ------------------------------ | ---------------------------------------------------- | ------------------------------------------------------ |
| `AnalysisServiceRuleInfraTest` | `okdRuleMatchesOkdContainerService()`                | Совместимость правила `okd` с сервисом `okd_container` |
| `AnalysisServiceRuleInfraTest` | `okdContainerRuleMatchesOkdContainer()`              | Совпадение `okd_container` → `okd_container`           |
| `AnalysisServiceRuleInfraTest` | `vmRuleDoesNotMatchOkdContainer()`                   | Несовпадение `vm` и `okd_container`                    |
| `AnalysisServiceRuleInfraTest` | `okdContainerRuleDoesNotMatchNamespaceOkdResource()` | `okd_container` не матчится на `okd` namespace         |


#### `RecommendationRulesIT`

Файл: `src/test/java/com/metricsapp/RecommendationRulesIT.java`

- **Что проверяет**: **все** включённые формульные правила из `recommendation_rule`:
  - тест читает список правил из БД
  - требует, чтобы каждое правило было покрыто сценариями (иначе тест падает)
  - для каждого правила прогоняет сценарии, включая граничные значения
  - значения метрик под сценарий записываются в `metrics`, затем выполняется `POST /analyze` или `/analyze-resource`

Таблица проверок:


| Класс                   | Метод                                              | Что тестируется                                                                                                        |
| ----------------------- | -------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------- |
| `RecommendationRulesIT` | `allEnabledRulesAreCoveredAndBehaveOnBoundaries()` | 100% coverage по всем enabled правилам + корректная сработка на границах (`> vs >=`, guards `LIMITS > 0`, `TOTAL > 0`) |


#### `KeycloakAnalyticsServiceIT`

Файл: `src/test/java/com/metricsapp/KeycloakAnalyticsServiceIT.java`

- **Что проверяет**: Keycloak analytics поверх `app_metrics` (без реального Keycloak): pivot и users summary.

#### `SqlScriptsSmokeIT`

Файл: `src/test/java/com/metricsapp/SqlScriptsSmokeIT.java`

- **Что проверяет**: что после **Flyway** и `fill_data_tests.sql` ключевые таблицы непустые (схема + сиды согласованы).

## 4) Что тестируется “глубоко”, а что пока поверхностно

### 4.1. Глубоко/надёжно

- **Слой API + БД**: базовые эндпоинты и выборки поверх реальной схемы.
- **Парсер Prometheus**: ключевые режимы `response_parse` + проверка “все метрики каталога парсятся”.
- **Запись метрик**: путь записи точек через `/metric/load` (с mocked HTTP).
- **Правила рекомендаций**: проверка всех enabled правил с граничными сценариями.
- **Discovery `FIND_CONTAINERS`**: создание/обновление объектов по ответу Prometheus.

### 4.2. Ограничения покрытия и что не автоматизировано

Перечень «рискованных» зон бэкенда и ссылки на конкретные тесты — в **§7**. Здесь — только зазоры, которые §7 не закрывает или которые важно держать в голове отдельно.

- **Collector queue** (`CollectorRunWorker`): основные сценарии и `SKIP LOCKED` описаны в §7.4 и в §3 (`CollectorRunWorkerIT`); при изменении планировщика имеет смысл дополнять IT под новые ветки.
- **UI**: есть **минимальный E2E** на Playwright (открытие статики), но он **не проверяет** работу динамического рендера и реальных ответов бэкенда (в корпоративных средах CDN/внешняя сеть может быть недоступна). Совместимость **HTTP-контракта** для типичных списков и query-параметров по-прежнему фиксируется `FiltersCombinationsIT` (§3.1).

## 5) Как запускать тесты

### 5.1. Быстро: только unit-тесты (без Docker)

```bash
mvn -q test
```

### 5.2. Полный прогон: unit + integration (*IT, нужен Docker)

Важно: интеграционные тесты в этом проекте помечены суффиксом `*IT` и используют Testcontainers, поэтому без Docker они не запустятся.

```bash
mvn -q -DskipITs=false verify
```

### 5.3. Конкретный тест/класс

```bash
# unit-тест:
mvn -q test "-Dtest=FormulaEvaluatorTest"

# integration test (*IT):
mvn -q -DskipITs=false verify "-Dit.test=MetricLoadIT"
```

### 5.4. Требования окружения

- Для интеграционных тестов нужен **доступный Docker**, т.к. используется Testcontainers.
- Если Docker недоступен, тесты с `PostgresIntegrationTestBase` будут падать на старте контекста.

### 5.5. Минимальный UI E2E (Playwright)

Эти тесты запускают локальный статический сервер для `docker/ui/static` и проверяют базовые сценарии UI **в браузере**.

Сценарии сейчас минимальные, но полезные:

- **Дашборд**: страница открылась и рассчиталась статистика (сервисы/метрики/правила) на мокнутых ответах API.
- **Конфигурация → Каталог метрик**: вкладка открывается и список метрик не пустой.

Один раз на машину (или после очистки `node_modules`):

```bash
npm install
```

Запуск:

```bash
npm run test:ui
```

Примечание: конфиг использует **системный Microsoft Edge** (`channel: msedge`), чтобы не требовать скачивания браузеров Playwright (часто блокируется корпоративной сетью).

### 5.6. UI E2E “live” (Playwright + docker compose)

Это вариант “по-взрослому”: поднимается **настоящий** бэкенд + PostgreSQL через `docker compose`, Flyway создаёт схему и заливает сиды, после чего Playwright проверяет UI на реальном API (без моков).

Запуск:

```bash
npm run test:ui:live
```

Важно:

- Нужен **Docker** (используется `docker compose`).
- Скрипт поднимет окружение, дождётся готовности по `/dict/infra-types`, прогонит тесты и затем сделает `down -v` (чтобы следующий прогон был повторяемым).

## 6) Принципы написания новых тестов (рекомендации)

- Новую бизнес-логику по формулам/агрегации — по возможности покрывать **unit-тестами** (быстро и детерминированно).
- Для изменений в API/SQL — добавлять/обновлять **integration tests** с Postgres.
- Внешние HTTP-зависимости (Prometheus/Keycloak) в тестах:
  - мокать на уровне клиента (`@MockBean`) там, где есть отдельный бин-клиент (загрузка метрик, discovery);
  - для **проб коллекторов** (`CollectorProbeService`, прямой `HttpClient`) — **WireMock**, см. `CollectorProbeServiceWireMockTest`.

## 7) Реестр «рискованных» зон и где они покрыты тестами

Раньше этот раздел был списком «идей». Ниже — **актуальное соответствие**: что проверяется и в каком классе/методе. Добавляя новую рискованную зону, дополняйте таблицу и тест.

**Ограничение схемы БД:** в `metrics` первичный ключ включает `metric_date`, поэтому сценарий «несколько точек в один календарный день для одной метрики» в IT не моделируется; агрегация `max/min/avg/last` проверяется **по одной точке на день** на нескольких днях (`AnalysisAggregationIT`).

### 7.1. Анализ и агрегация по `metric_catalog.aggregation`

| Класс                   | Метод                                                | Статус |
| ----------------------- | ---------------------------------------------------- | ------ |
| `AnalysisAggregationIT` | `aggregateUsesMetricCatalogPolicy_maxMinAvgLast()` | Реализовано |
| `AnalysisAggregationIT` | `analyzeIgnoresDisabledMetricViaCollectConfig()`     | Реализовано |
| `AnalysisAggregationIT` | `analyzeTreatsMissingMetricAsNotAvailable()`         | Реализовано |

### 7.2. Формулы (`FormulaEvaluator`)

| Класс                 | Метод                                   | Статус |
| --------------------- | --------------------------------------- | ------ |
| `FormulaEvaluatorTest` | `supportsAndOrNotAndComparisons()`      | Реализовано |
| `FormulaEvaluatorTest` | `supportsFunctions_absRoundMinMax()`    | Реализовано |
| `FormulaEvaluatorTest` | `divisionByZeroReturnsError()`          | Реализовано |
| `FormulaEvaluatorTest` | `unknownMetricReturnsError()`           | Реализовано |
| `FormulaEvaluatorTest` | `arithmeticPrecedenceAndModulo()`       | Реализовано (`+`/`*` приоритет, скобки, `%`) |

### 7.3. Шаблоны Prometheus, merge JSON, подстановка плейсхолдеров

| Класс                     | Метод                                                       | Статус |
| ------------------------- | ----------------------------------------------------------- | ------ |
| `MetricTemplateResolveIT` | `resolveOkdContainerSubstitutesNamespaceAndContainer()`     | Реализовано |
| `MetricTemplateResolveIT` | `resolveOkdContainerByInfraTypeAndIds()`                  | Реализовано |
| `MetricTemplateResolveIT` | `resolveVmSubstitutesHostnameAndExporterPort()`            | Реализовано |
| `MetricTemplateResolveIT` | `resolveVmByInfraTypeAndVirtualMachineId()`                 | Реализовано |
| `MetricTemplateResolveIT` | `resolveOkdNamespaceByInfraTypeAndOkdId()`                  | Реализовано |
| `MetricTemplateResolveIT` | `resolveMergesContainerCollectConfigOverride()`            | Реализовано |
| `JsonMergeTest`           | `deepMergeOverwritesAndPreservesFields()`                   | Реализовано |
| `JsonMergeTest`           | `replaceInJsonStringsRecursively()`                         | Реализовано |

### 7.4. Очередь сборщика (`CollectorRunWorker`)

| Класс                 | Метод                                   | Статус |
| --------------------- | --------------------------------------- | ------ |
| `CollectorRunWorkerIT` | `claimNextRunIdIsSkipLockedSafe()`     | Реализовано |
| `CollectorRunWorkerIT` | `processRunWritesSuccessAndCounts()`   | Реализовано |
| `CollectorRunWorkerIT` | `processRunCapturesErrorsButContinues()` | Реализовано |

### 7.5. Keycloak analytics (данные `app_metrics`, без реального Keycloak)

| Класс                        | Метод                                  | Статус |
| ---------------------------- | -------------------------------------- | ------ |
| `KeycloakAnalyticsServiceIT` | `pivotBuildsDatesAndRows()`          | Реализовано |
| `KeycloakAnalyticsServiceIT` | `usersSummaryReturnsDistinctLogins()` | Реализовано |
| `KeycloakAnalyticsServiceIT` | `pivotWithBreakdownListsDistinctLogins()` | Реализовано (`breakdown=true`) |

### 7.6. Контракты API: 400 / 404 / 409 и PEC

| Класс             | Метод (примеры) | Статус |
| ----------------- | --------------- | ------ |
| `ApiValidationIT` | `metricLoadRejectsBadDateRange`, `metricLoadReturns404WhenMetricMissing`, `analyzeResourceRejectsUnsupportedInfra`, `serviceCrudReturns404OnMissing`, `metricListRejectsMissingDates`, `recommendationRulesPartialPutUpdatesName`, `getProductReturns404WhenMissing`, `getEnvironmentReturns404WhenMissing`, `getMetricCatalogReturns404WhenMissing`, `putRecommendationRuleReturns404WhenMissing`, `createOkdReturns409WhenOkdAlreadyExists`, `createOkdPodReturns409OnDuplicatePair`, `patchOkdPodReturns409WhenTargetOkdAlreadyHasSameService` | Реализовано |
| `PecSyncOkdPodsIT` | `putPecWithOkdPodsSyncsOkdPodRows()` | Реализовано |

### 7.7. Сиды и DDL после скриптов

| Класс              | Метод                           | Статус |
| ------------------ | ------------------------------- | ------ |
| `SqlScriptsSmokeIT` | `dbInitializedWithAllScripts()` | Реализовано |



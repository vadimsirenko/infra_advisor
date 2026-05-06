## Документация InfraAdvisor

Цель: чтобы новый человек за 10–15 минут понял **что это**, **как запустить**, **как устроено**, **где что менять**.

### 1) Быстрый старт

- **Локальный запуск (Docker)**: `LOCAL_RUN.md`
- **Переменные окружения (env)**: `ENV.md`
- **Секреты и доступ (Basic Auth)**: `SECRETS.md`
- **Тесты**: `TESTING.md`
- **Эксплуатация (runbook)**: `RUNBOOK.md`
- **GitLab CI/CD (сборка образов и выкат)**: `GITLAB_CI_CD.md`
- **Внутренняя сеть и контуры dev / test / prod**: `CONTOURS.md`
- **Как вносить изменения**: `CONTRIBUTING.md`

---

### 2) Что делает система (для “не в теме”)

- **Обзор (что это и как работает)**: `OVERVIEW.md`
- **Архитектура и потоки данных**: `ARCHITECTURE.md`
- **Глоссарий терминов**: `GLOSSARY.md`
- **Модель данных (сущности и связи БД)**: `DATA_MODEL.md`
- **База данных (PostgreSQL: схема и правила)**: `DB.md`
- **REST API (краткая карта)**: `API.md`

---

### 3) Справочники и шаблоны

- **Каталог шаблонов Prometheus (готовые JSON для `default_request_template`)**: `prometheus-templates-catalog.md`
- **Импорт продуктов / контуров / OKD и VM из CSV (постановка)**: `INFRA_CSV_IMPORT.md` · пример `scripts/infra.csv`
- **План реализации и тестирования импорта CSV**: `PLAN_INFRA_CSV_IMPORT.md`

---

### 3.1) Архитектурные решения (ADR)

- `adr/0001-metrics-one-point-per-day.md`
- `adr/0002-collect-target-as-normalized-key.md`
- `adr/0003-ui-as-static-assets.md`
- `adr/0004-recommendations-as-formulas.md`
- `adr/0005-basic-auth-for-internal-stands.md`

---

### 4) План работ

- **Backlog**: `BACKLOG.md`

---

### 5) Методология и бренд

Эти документы **не редактируем** (по договорённости), но держим рядом для полноты:

- `METHODOLOGY/METHODOLOGY.v2.md` (актуальная методология; корневой `METHODOLOGY.md` удалён)
- `NLMK_BRAND_BOOK.md`

---

### 6) “Глубокая” спецификация

Если нужна максимально подробная постановка (много страниц, таблиц и требований) — см. `SPECIFICATION.md` (в т.ч. **§7.8** — модальные окна и уведомления SPA).


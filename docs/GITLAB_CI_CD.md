# Развёртывание в GitLab CI/CD

Навигация: `INDEX.md`

Документ для тех, кто хочет **собирать и выкатывать** приложение через GitLab (pipeline, контейнерный реестр, окружения). Локальный Docker Compose описан в `LOCAL_RUN.md`; переменные приложения — в `ENV.md`, секреты — в `SECRETS.md`.

**Контуры:** типичная цель — **внутренняя сеть** и отдельные стенды **dev / test / prod** (разные БД и `PROM_URL`, один образ — разные env). См. **`CONTOURS.md`**.

**Схема БД:** изменения только в `src/main/resources/db/migration/`; проверка — интеграционные тесты Maven (`maven_integration_tests` на защищённых ветках).

---

## 1) Что именно деплоим

В репозитории два артефакта:

| Компонент | Как собирается | Образ |
|-----------|----------------|--------|
| **Backend** (Spring Boot) | `mvn -DskipTests package` → JAR `target/infra-advisor-backend-*-exec.jar`, затем `docker build -f docker/app/Dockerfile` | API на порту **8080** |
| **UI** (статика + nginx) | `docker build -f docker/ui/Dockerfile` (контекст — корень репо) | nginx на порту **80** |

Важно для backend-образа: в `docker/app/Dockerfile` **нет** сборки Maven внутри контейнера — JAR должен уже лежать в `target/` (так проще в корпоративных сетях с SSL-инспекцией). В CI сначала шаг Maven, потом `docker build`.

---

## 2) Что нужно в GitLab

1. **Runner** с исполнителем **docker** или **kubernetes** (или shell + установленные Maven 17 и Docker — реже).
2. **Container Registry** GitLab (или внешний Harbor/Nexus) — куда пушить теги образов.
3. **Переменные CI/CD** (см. §4) — пароли и URL не хранить в `.gitlab-ci.yml`, только в настройках проекта/группы.

---

## 3) Рекомендуемые стадии пайплайна

Удобное разделение:

1. **build** — тесты (по желанию) и `mvn package` (или только package без тестов на hotfix-ветке — политика команды).
2. **image** — сборка и пуш Docker-образов (backend, UI) с тегом `:$CI_COMMIT_SHORT_SHA` и при релизе `:latest` / semver.
3. **deploy** — вызов вашего способа выката: Helm/Kubernetes, docker compose на ВМ, Ansible, GitLab Agent — **этот репозиторий не фиксирует** конкретный механизм; ниже — общие требования к рантайму.

На **merge request** обычно гоняют только тесты и при необходимости сборку без пуша в registry. На **main/tag** — пуш образов и деплой.

---

## 4) Переменные CI/CD (минимум)

Задайте в GitLab: **Settings → CI/CD → Variables**.

| Переменная | Зачем | Защита |
|------------|--------|--------|
| `CI_REGISTRY_USER` / `CI_REGISTRY_PASSWORD` | Для `docker login` к registry GitLab часто **не нужны** в job: GitLab подставляет `CI_JOB_TOKEN` | — |
| Свои переменные для деплоя | Например `KUBE_CONFIG` (base64), URL API кластера, токен | Masked + Protected по ветке |

Переменные **приложения** (Postgres, Prometheus, Basic Auth) задаются уже **на стенде** — в Kubernetes Secret / docker-compose env / переменных GitLab **только если** вы пробрасываете их из CI в шаблон манифеста (осторожно: не печатать в лог). Список имён: `ENV.md`, `SECRETS.md`.

Полезные встроенные переменные GitLab: `CI_REGISTRY_IMAGE`, `CI_COMMIT_SHORT_SHA`, `CI_COMMIT_TAG`, `CI_JOB_TOKEN`.

---

## 5) База данных и миграции

- В **docker dev** схему и справочники накатывает **Flyway** при старте приложения (профиль `docker`). Демо-объекты не создаются автоматически.
- На **проде** обычно Flyway включён вместе с приложением; если накатываете SQL отдельным шагом — **зафиксируйте политику** в команде, чтобы версия JAR и схема БД не разъезжались.

После выката проверка: `GET /actuator/health`, см. `RUNBOOK.md`.

---

## 6) Файл `.gitlab-ci.yml` в корне репозитория

В корне лежит рабочий **`/.gitlab-ci.yml`**. Подправьте под ваш процесс:

- имена веток (`rules`) под ваш flow;
- включение/выключение IT (нужен Docker на runner, часто **privileged** для DinD);
- при необходимости добавьте стадию `deploy` под ваш инструмент.

Идея пайплайна:

- образ **Maven** собирает JAR;
- образ **Docker** (docker-in-docker) логинится в GitLab Registry и собирает **два** Dockerfile’а с тегами вида `$CI_REGISTRY_IMAGE/infra-advisor-backend:$CI_COMMIT_SHORT_SHA` и `$CI_REGISTRY_IMAGE/infra-advisor-ui:$CI_COMMIT_SHORT_SHA` (см. переменные `IMAGE_APP` / `IMAGE_UI` в `.gitlab-ci.yml`).

Если у вас запрещён DinD, используйте **Kaniko** для сборки образов без демона Docker — тогда замените job `image:docker` на kaniko-executor (это уже настройка инфраструктуры, не кода проекта).

---

## 7) UI: корпоративная сеть и npm

Сборка UI-образа тянет пакеты из npm. При ошибках SSL в `docker/ui/Dockerfile` предусмотрен build-arg `NPM_STRICT_SSL` (см. комментарии в Dockerfile и `LOCAL_RUN.md`). В CI передавайте только если политика безопасности организации это разрешает.

---

## 8) Чеклист после первого деплоя

1. Образы в registry с ожидаемыми тегами.  
2. Поды/контейнеры с env из `ENV.md` (в первую очередь `POSTGRES_*`, `PROM_URL`).  
3. `GET /actuator/health` = UP.  
4. Swagger или UI открывается; при Basic Auth — см. `SECRETS.md`.  
5. Фоновый коллектор: при необходимости `collector.run-worker.enabled` и `COLLECTOR_RUN_WORKER_*` — см. `application.yml` и `RUNBOOK.md`.

---

## 9) Связанные документы

- `ENV.md` — таблица переменных окружения приложения.  
- `SECRETS.md` — Basic Auth и что не коммитить.  
- `RUNBOOK.md` — эксплуатация и типовые сбои.  
- `ARCHITECTURE.md` — несколько реплик API и `CollectorRunWorker`.

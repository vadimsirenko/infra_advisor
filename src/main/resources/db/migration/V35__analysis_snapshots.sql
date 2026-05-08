-- Снапшоты анализа для карточки ресурса.
-- Цель: обе панели UI (список правил и сайзинг/дельты) читают один и тот же сохранённый результат,
-- чтобы не возникало расхождений между разными API и разными моментами пересчёта.

CREATE TABLE analysis_run (
  id BIGSERIAL PRIMARY KEY,
  -- Период анализа (как в /analyze*): включительно по датам, но хранится как timestamp.
  from_ts TIMESTAMPTZ NOT NULL,
  to_ts   TIMESTAMPTZ NOT NULL,

  -- Для удобства фильтрации/отчётов. Могут быть NULL (если ресурс не привязан к продукту/контуру).
  product_id      INTEGER REFERENCES product (id) ON DELETE SET NULL,
  environment_id  INTEGER REFERENCES environment (id) ON DELETE SET NULL,

  -- Тип ресурса: vm / okd / okd_container / docker / keycloak (коды из infra_type.code).
  infra_type VARCHAR(64) NOT NULL REFERENCES infra_type (code),

  -- Идентификаторы ресурса (один из них должен быть заполнен в соответствии с infra_type).
  container_id        INTEGER REFERENCES container (id) ON DELETE SET NULL,
  okd_id              INTEGER REFERENCES okd (id) ON DELETE SET NULL,
  virtual_machine_id  INTEGER REFERENCES virtual_machine (id) ON DELETE SET NULL,

  -- Зафиксированный collect_target, чтобы всегда считать и отображать один и тот же контекст метрик.
  collect_target_id INTEGER REFERENCES collect_target (id) ON DELETE SET NULL,

  -- Версия правил: хэш от набора enabled-правил (id+updated_at/formula+status+tags и т.п.).
  rules_version VARCHAR(128) NOT NULL DEFAULT '',

  status VARCHAR(16) NOT NULL DEFAULT 'queued',
  created_at   TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  claimed_at   TIMESTAMPTZ,
  completed_at TIMESTAMPTZ,
  error_message TEXT
);

CREATE INDEX idx_analysis_run_status_created_at ON analysis_run (status, created_at);
CREATE INDEX idx_analysis_run_resource_period ON analysis_run (infra_type, container_id, okd_id, virtual_machine_id, from_ts, to_ts);
CREATE INDEX idx_analysis_run_collect_target ON analysis_run (collect_target_id);

CREATE TABLE analysis_recommendation (
  id BIGSERIAL PRIMARY KEY,
  run_id BIGINT NOT NULL REFERENCES analysis_run (id) ON DELETE CASCADE,
  recommendation_rule_id INTEGER NOT NULL REFERENCES recommendation_rule (id) ON DELETE RESTRICT,

  methodology_code VARCHAR(255) NOT NULL DEFAULT '',
  result_status VARCHAR(64) NOT NULL DEFAULT '',
  description TEXT NOT NULL DEFAULT '',

  confidence DOUBLE PRECISION,
  coverage_days_present INTEGER,
  coverage_days_needed  INTEGER,

  -- Формула после подготовки (окна → переменные), чтобы в UI можно было объяснять «как считали».
  prepared_formula TEXT,
  -- Значения переменных формулы (и дополнительные справочные значения) — JSON массив.
  formula_context JSONB,

  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_analysis_recommendation_run_id ON analysis_recommendation (run_id);
CREATE INDEX idx_analysis_recommendation_rule_id ON analysis_recommendation (recommendation_rule_id);

CREATE TABLE analysis_sizing_delta (
  id BIGSERIAL PRIMARY KEY,
  run_id BIGINT NOT NULL REFERENCES analysis_run (id) ON DELETE CASCADE,
  collect_target_id INTEGER REFERENCES collect_target (id) ON DELETE SET NULL,

  -- Опциональная ссылка на «главное» правило, которое объясняет дельту по измерению (если есть).
  recommendation_rule_id INTEGER REFERENCES recommendation_rule (id) ON DELETE SET NULL,

  cpu_delta DOUBLE PRECISION NOT NULL DEFAULT 0,
  ram_delta DOUBLE PRECISION NOT NULL DEFAULT 0,
  hdd_delta DOUBLE PRECISION NOT NULL DEFAULT 0,

  -- Полная строка сайзинга, чтобы UI мог показать As-Is/To-Be/Delta без дополнительных запросов.
  sizing_row JSONB,

  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_analysis_sizing_delta_run_id ON analysis_sizing_delta (run_id);

-- Единый актуальный снэпшот анализа на collect_target (без истории в читаемой модели).
-- Источник истины для карточки, УР, дашборда, Excel после перехода с analysis_run + analysis_sizing_delta.

CREATE TABLE resource_analysis_snapshot (
  id BIGSERIAL PRIMARY KEY,
  collect_target_id INTEGER NOT NULL REFERENCES collect_target (id) ON DELETE CASCADE,
  infra_type VARCHAR(64) NOT NULL REFERENCES infra_type (code),
  virtual_machine_id INTEGER REFERENCES virtual_machine (id) ON DELETE CASCADE,
  okd_id INTEGER REFERENCES okd (id) ON DELETE CASCADE,
  container_id INTEGER REFERENCES container (id) ON DELETE CASCADE,
  product_id INTEGER REFERENCES product (id) ON DELETE SET NULL,
  environment_id INTEGER REFERENCES environment (id) ON DELETE SET NULL,
  from_ts TIMESTAMPTZ NOT NULL,
  to_ts TIMESTAMPTZ NOT NULL,
  metric_context JSONB NOT NULL DEFAULT '{}'::jsonb,
  sizing_row JSONB,
  cpu_delta DOUBLE PRECISION NOT NULL DEFAULT 0,
  ram_delta DOUBLE PRECISION NOT NULL DEFAULT 0,
  hdd_delta DOUBLE PRECISION NOT NULL DEFAULT 0,
  load_score DOUBLE PRECISION,
  has_issues BOOLEAN NOT NULL DEFAULT FALSE,
  rules_version VARCHAR(256) NOT NULL DEFAULT '',
  analyzed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  CONSTRAINT uq_resource_analysis_snapshot_collect_target UNIQUE (collect_target_id)
);

CREATE INDEX idx_resource_analysis_snapshot_infra_vm
  ON resource_analysis_snapshot (infra_type, virtual_machine_id)
  WHERE virtual_machine_id IS NOT NULL;

CREATE INDEX idx_resource_analysis_snapshot_infra_okd
  ON resource_analysis_snapshot (infra_type, okd_id)
  WHERE okd_id IS NOT NULL;

CREATE INDEX idx_resource_analysis_snapshot_infra_container
  ON resource_analysis_snapshot (infra_type, container_id)
  WHERE container_id IS NOT NULL;

CREATE INDEX idx_resource_analysis_snapshot_product_env
  ON resource_analysis_snapshot (product_id, environment_id);

-- FIRED: сработавшие правила (при нулевых дельтах после выравнивания строк не вставляем).
-- WINNER: победитель по оси cpu|ram|disk для правой колонки (не больше одного на ось).
CREATE TABLE resource_analysis_snapshot_rule (
  id BIGSERIAL PRIMARY KEY,
  snapshot_id BIGINT NOT NULL REFERENCES resource_analysis_snapshot (id) ON DELETE CASCADE,
  kind VARCHAR(16) NOT NULL,
  competition_rank INTEGER,
  axis VARCHAR(8),
  recommendation_rule_id INTEGER NOT NULL REFERENCES recommendation_rule (id) ON DELETE RESTRICT,
  methodology_code VARCHAR(255) NOT NULL DEFAULT '',
  result_status VARCHAR(64) NOT NULL DEFAULT '',
  description TEXT NOT NULL DEFAULT '',
  prepared_formula TEXT,
  formula_context JSONB,
  confidence VARCHAR(32),
  coverage_days_present INTEGER,
  coverage_days_needed INTEGER,
  blocked_by JSONB,
  notes TEXT NOT NULL DEFAULT '',
  CONSTRAINT chk_resource_analysis_snapshot_rule_kind
    CHECK (kind IN ('FIRED', 'WINNER')),
  CONSTRAINT chk_resource_analysis_snapshot_rule_fired_rank
    CHECK (kind <> 'FIRED' OR competition_rank IS NOT NULL),
  CONSTRAINT chk_resource_analysis_snapshot_rule_winner_axis
    CHECK (kind <> 'WINNER' OR (axis IS NOT NULL AND axis IN ('cpu', 'ram', 'disk')))
);

CREATE INDEX idx_resource_analysis_snapshot_rule_snapshot
  ON resource_analysis_snapshot_rule (snapshot_id);

CREATE UNIQUE INDEX uq_resource_analysis_snapshot_rule_winner_axis
  ON resource_analysis_snapshot_rule (snapshot_id, axis)
  WHERE kind = 'WINNER';

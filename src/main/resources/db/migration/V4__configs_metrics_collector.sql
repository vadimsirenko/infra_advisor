-- Конфиги сбора, таблица metrics, app_metrics, журнал запусков коллектора и ошибок.

CREATE TABLE okd_collect_config (
  id SERIAL PRIMARY KEY,
  okd_id INTEGER NOT NULL REFERENCES okd (id) ON DELETE CASCADE,
  metric_id INTEGER NOT NULL REFERENCES metric_catalog (id) ON DELETE CASCADE,
  handler_type VARCHAR(64) NOT NULL REFERENCES handler_type (code),
  request_data JSONB,
  interval_sec INTEGER,
  enabled BOOLEAN NOT NULL DEFAULT true,
  CONSTRAINT okd_collect_config_okd_metric_key UNIQUE (okd_id, metric_id)
);

CREATE TABLE virtual_machine_collect_config (
  id SERIAL PRIMARY KEY,
  virtual_machine_id INTEGER NOT NULL REFERENCES virtual_machine (id) ON DELETE CASCADE,
  metric_id INTEGER NOT NULL REFERENCES metric_catalog (id) ON DELETE CASCADE,
  handler_type VARCHAR(64) NOT NULL REFERENCES handler_type (code),
  request_data JSONB,
  interval_sec INTEGER,
  enabled BOOLEAN NOT NULL DEFAULT true,
  CONSTRAINT vm_collect_config_vm_metric_key UNIQUE (virtual_machine_id, metric_id)
);

CREATE TABLE container_collect_config (
  id SERIAL PRIMARY KEY,
  metric_id INTEGER NOT NULL REFERENCES metric_catalog (id) ON DELETE CASCADE,
  container_id INTEGER NOT NULL REFERENCES container (id) ON DELETE CASCADE,
  handler_type VARCHAR(64) NOT NULL REFERENCES handler_type (code),
  request_data JSONB,
  interval_sec INTEGER,
  enabled BOOLEAN NOT NULL DEFAULT true,
  CONSTRAINT container_collect_config_metric_id_container_id_key
    UNIQUE (metric_id, container_id)
);

CREATE TABLE product_env_metric_config (
  id SERIAL PRIMARY KEY,
  product_environment_id INTEGER NOT NULL
    REFERENCES product_environment (id) ON DELETE CASCADE,
  metric_id INTEGER NOT NULL REFERENCES metric_catalog (id) ON DELETE CASCADE,
  enabled BOOLEAN NOT NULL DEFAULT true,
  request_data JSONB,
  CONSTRAINT product_env_metric_config_product_environment_id_metric_id_key
    UNIQUE (product_environment_id, metric_id)
);

-- Временной ряд: факт привязан к collect_target (контейнер / ВМ / OKD).
CREATE TABLE metrics (
  metric_date DATE NOT NULL,
  ts TIMESTAMPTZ NOT NULL,
  collect_target_id INTEGER NOT NULL REFERENCES collect_target (id) ON DELETE CASCADE,
  metric_id INTEGER NOT NULL REFERENCES metric_catalog (id) ON DELETE CASCADE,
  value DOUBLE PRECISION NOT NULL,
  PRIMARY KEY (metric_date, collect_target_id, metric_id)
);

CREATE INDEX idx_metrics_target_metric_date ON metrics (collect_target_id, metric_id, metric_date);
CREATE INDEX idx_metrics_target_date_desc ON metrics (collect_target_id, metric_date DESC);

-- Keycloak: согласно KeycloakAnalyticsService (product_id + environment_id)
CREATE TABLE app_metrics (
  id BIGSERIAL PRIMARY KEY,
  product_id INTEGER NOT NULL REFERENCES product (id) ON DELETE CASCADE,
  environment_id INTEGER NOT NULL REFERENCES environment (id) ON DELETE CASCADE,
  metric_id INTEGER NOT NULL REFERENCES metric_catalog (id) ON DELETE CASCADE,
  activity_date DATE NOT NULL,
  url TEXT NOT NULL DEFAULT '',
  login VARCHAR(512) NOT NULL DEFAULT '',
  value DOUBLE PRECISION NOT NULL
);

CREATE INDEX idx_app_metrics_analytics
  ON app_metrics (activity_date, metric_id, product_id, environment_id);

-- Частые запросы: список пользователей (distinct login) по периоду и env
CREATE INDEX idx_app_metrics_login_by_range
  ON app_metrics (activity_date, metric_id, environment_id, login)
  WHERE login != '';

CREATE TABLE collector_run_log (
  id SERIAL PRIMARY KEY,
  collector_type VARCHAR(32) NOT NULL,
  trigger_source VARCHAR(16) NOT NULL DEFAULT 'cli',
  days INTEGER NOT NULL,
  date_slice_from DATE NOT NULL,
  date_slice_to DATE NOT NULL,
  infra_type VARCHAR(32),
  started_at TIMESTAMPTZ NOT NULL,
  claimed_at TIMESTAMPTZ,
  iteration_finished_at TIMESTAMPTZ,
  completed_at TIMESTAMPTZ,
  status VARCHAR(16) NOT NULL DEFAULT 'running',
  service_metrics_count INTEGER NOT NULL DEFAULT 0,
  app_metrics_count INTEGER NOT NULL DEFAULT 0,
  error_message TEXT,
  product_id INTEGER,
  environment_id INTEGER,
  container_id INTEGER,
  okd_id INTEGER,
  virtual_machine_id INTEGER,
  metric_id INTEGER
);

CREATE INDEX idx_collector_run_log_started_at ON collector_run_log (started_at);

CREATE TABLE collector_run_errors (
  id BIGSERIAL PRIMARY KEY,
  run_id INTEGER NOT NULL REFERENCES collector_run_log (id) ON DELETE CASCADE,
  metric_id INTEGER,
  collect_target_id INTEGER,
  config TEXT NOT NULL DEFAULT '',
  request TEXT NOT NULL DEFAULT '',
  response TEXT NOT NULL DEFAULT '',
  message TEXT NOT NULL DEFAULT '',
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_collector_run_errors_run_id ON collector_run_errors (run_id);

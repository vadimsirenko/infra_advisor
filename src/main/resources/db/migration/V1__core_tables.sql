-- Ядро домена: продукты, контейнеры, справочники типов, пустой каталог метрик и правила (структура).
-- Следующие миграции: окружения продуктов, OKD/ВМ, цели сбора, конфиги, ряды, очередь коллектора.

CREATE TABLE environment (
  id    SERIAL PRIMARY KEY,
  code  VARCHAR(255) NOT NULL,
  name  VARCHAR(255) NOT NULL,
  CONSTRAINT environment_code_key UNIQUE (code)
);

CREATE TABLE product (
  id    SERIAL PRIMARY KEY,
  code  VARCHAR(255) NOT NULL,
  name  VARCHAR(255) NOT NULL,
  description TEXT,
  CONSTRAINT product_code_key UNIQUE (code)
);

CREATE TABLE container (
  id   SERIAL PRIMARY KEY,
  product_id INTEGER NOT NULL REFERENCES product (id) ON DELETE CASCADE,
  code VARCHAR(255) NOT NULL,
  name VARCHAR(255) NOT NULL,
  CONSTRAINT uq_container_product_code UNIQUE (product_id, code)
);

CREATE INDEX idx_container_product_id ON container (product_id);

-- --- Dicts: infra types / handler types / aggregation policies -----------------
CREATE TABLE handler_type (
  code VARCHAR(64) PRIMARY KEY,
  name VARCHAR(255) NOT NULL,
  description TEXT
);

CREATE TABLE aggregation_policy (
  code VARCHAR(32) PRIMARY KEY,
  description TEXT NOT NULL
);

CREATE TABLE infra_type (
  code VARCHAR(64) PRIMARY KEY,
  name VARCHAR(255) NOT NULL,
  description TEXT,
  default_handler_type VARCHAR(64) NOT NULL REFERENCES handler_type (code)
);

CREATE TABLE metric_catalog (
  id SERIAL PRIMARY KEY,
  code VARCHAR(255) NOT NULL,
  name VARCHAR(255) NOT NULL,
  description TEXT,
  unit VARCHAR(255),
  infra_type VARCHAR(64) NOT NULL REFERENCES infra_type (code),
  aggregation VARCHAR(32) NOT NULL DEFAULT 'max' REFERENCES aggregation_policy (code),
  handler_type VARCHAR(64) NOT NULL DEFAULT 'prometheus' REFERENCES handler_type (code),
  default_request_template JSONB,
  metric_coeff INTEGER NOT NULL DEFAULT 1,
  CONSTRAINT uq_metric_catalog_code_infra UNIQUE (code, infra_type),
  CONSTRAINT metric_catalog_metric_coeff_chk CHECK (metric_coeff >= 1)
);

CREATE TABLE recommendation_rule (
  id SERIAL PRIMARY KEY,
  name VARCHAR(255) NOT NULL,
  infra_type VARCHAR(64) NOT NULL REFERENCES infra_type (code),
  result_status VARCHAR(64) NOT NULL,
  formula TEXT,
  description TEXT,
  priority INTEGER NOT NULL DEFAULT 100,
  enabled BOOLEAN NOT NULL DEFAULT true
);

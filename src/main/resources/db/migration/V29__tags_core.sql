-- Тэги: справочник + связи многие-ко-многим с объектами инфры, метриками и правилами.
-- Идея: у объекта/метрики/правила может быть несколько тэгов.
-- При подборе метрик/правил мы будем использовать пересечение тэгов.

CREATE TABLE tag (
  id SERIAL PRIMARY KEY,
  code VARCHAR(128) NOT NULL,
  name VARCHAR(255) NOT NULL,
  description TEXT,
  CONSTRAINT uq_tag_code UNIQUE (code)
);

-- --- Тэги объектов инфры ------------------------------------------------------

CREATE TABLE virtual_machine_tag (
  virtual_machine_id INTEGER NOT NULL REFERENCES virtual_machine (id) ON DELETE CASCADE,
  tag_id INTEGER NOT NULL REFERENCES tag (id) ON DELETE CASCADE,
  PRIMARY KEY (virtual_machine_id, tag_id)
);

CREATE INDEX idx_virtual_machine_tag_tag_id ON virtual_machine_tag (tag_id);

CREATE TABLE okd_tag (
  okd_id INTEGER NOT NULL REFERENCES okd (id) ON DELETE CASCADE,
  tag_id INTEGER NOT NULL REFERENCES tag (id) ON DELETE CASCADE,
  PRIMARY KEY (okd_id, tag_id)
);

CREATE INDEX idx_okd_tag_tag_id ON okd_tag (tag_id);

CREATE TABLE container_tag (
  container_id INTEGER NOT NULL REFERENCES container (id) ON DELETE CASCADE,
  tag_id INTEGER NOT NULL REFERENCES tag (id) ON DELETE CASCADE,
  PRIMARY KEY (container_id, tag_id)
);

CREATE INDEX idx_container_tag_tag_id ON container_tag (tag_id);

-- --- Тэги каталога метрик и правил -------------------------------------------

CREATE TABLE metric_catalog_tag (
  metric_id INTEGER NOT NULL REFERENCES metric_catalog (id) ON DELETE CASCADE,
  tag_id INTEGER NOT NULL REFERENCES tag (id) ON DELETE CASCADE,
  PRIMARY KEY (metric_id, tag_id)
);

CREATE INDEX idx_metric_catalog_tag_tag_id ON metric_catalog_tag (tag_id);

CREATE TABLE recommendation_rule_tag (
  rule_id INTEGER NOT NULL REFERENCES recommendation_rule (id) ON DELETE CASCADE,
  tag_id INTEGER NOT NULL REFERENCES tag (id) ON DELETE CASCADE,
  PRIMARY KEY (rule_id, tag_id)
);

CREATE INDEX idx_recommendation_rule_tag_tag_id ON recommendation_rule_tag (tag_id);


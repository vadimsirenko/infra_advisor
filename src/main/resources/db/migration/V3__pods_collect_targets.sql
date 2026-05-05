-- Связь под/контейнер с OKD, таблица collect_target и частичные уникальные индексы.

CREATE TABLE okd_pod (
  id SERIAL PRIMARY KEY,
  okd_id INTEGER NOT NULL REFERENCES okd (id) ON DELETE CASCADE,
  container_id INTEGER NOT NULL REFERENCES container (id) ON DELETE CASCADE,
  replic_count INTEGER NOT NULL DEFAULT 0,
  CONSTRAINT uq_okd_pod_okd_container UNIQUE (okd_id, container_id)
);

-- Единая цель сбора Prometheus-метрик: контейнер | ВМ | OKD (одна ссылка на строку).
CREATE TABLE collect_target (
  id SERIAL PRIMARY KEY,
  infra_type VARCHAR(64) NOT NULL REFERENCES infra_type (code),
  container_id INTEGER REFERENCES container (id) ON DELETE CASCADE,
  virtual_machine_id INTEGER REFERENCES virtual_machine (id) ON DELETE CASCADE,
  okd_id INTEGER REFERENCES okd (id) ON DELETE CASCADE,
  CONSTRAINT collect_target_infra_matches_ref CHECK (
    (infra_type = 'okd_container' AND container_id IS NOT NULL AND okd_id IS NOT NULL
      AND virtual_machine_id IS NULL)
    OR (infra_type = 'docker' AND container_id IS NOT NULL
      AND virtual_machine_id IS NULL AND okd_id IS NULL)
    OR (infra_type = 'vm' AND virtual_machine_id IS NOT NULL
      AND container_id IS NULL AND okd_id IS NULL)
    OR (infra_type = 'okd' AND okd_id IS NOT NULL
      AND container_id IS NULL AND virtual_machine_id IS NULL)
  )
);

-- okd_container: цель зависит от OKD (контур) + container
CREATE UNIQUE INDEX uq_collect_target_okd_container
  ON collect_target (okd_id, container_id)
  WHERE infra_type = 'okd_container' AND okd_id IS NOT NULL AND container_id IS NOT NULL;

-- docker: контейнер вне OKD-контекста
CREATE UNIQUE INDEX uq_collect_target_docker_container
  ON collect_target (container_id)
  WHERE infra_type = 'docker' AND container_id IS NOT NULL;

CREATE UNIQUE INDEX uq_collect_target_vm
  ON collect_target (virtual_machine_id)
  WHERE virtual_machine_id IS NOT NULL;

CREATE UNIQUE INDEX uq_collect_target_okd
  ON collect_target (okd_id)
  WHERE infra_type = 'okd' AND okd_id IS NOT NULL;

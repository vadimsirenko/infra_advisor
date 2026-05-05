-- Сиды: окружения (dev/test/…), handler_type, aggregation_policy, infra_type.
-- Идемпотентно (ON CONFLICT). Требует таблиц из V1.

INSERT INTO environment (code, name) VALUES
  ('dev', 'Разработки'),
  ('test', 'Тестовый'),
  ('preprod', 'Предпродуктивный'),
  ('prod', 'Продуктивный')
ON CONFLICT (code) DO UPDATE SET name = EXCLUDED.name;

-- --- Dicts: handler_type / aggregation_policy / infra_type ---------------------
INSERT INTO handler_type (code, name, description) VALUES
  ('prometheus', 'Prometheus / PromQL', 'OKD, VM, Docker — опрос через Prometheus Query API'),
  ('keycloak',  'Keycloak Events API',  'Авторизация / выход / ошибки входа через Keycloak REST Events'),
  ('docker',    'Docker API',           'Метрики контейнеров напрямую через Docker Engine API')
ON CONFLICT (code) DO UPDATE
  SET name = EXCLUDED.name,
      description = EXCLUDED.description;

INSERT INTO aggregation_policy (code, description) VALUES
  ('max',  'max — максимум за период'),
  ('min',  'min — минимум за период'),
  ('avg',  'avg — среднее за период'),
  ('last', 'last — последнее значение')
ON CONFLICT (code) DO UPDATE
  SET description = EXCLUDED.description;

INSERT INTO infra_type (code, name, description, default_handler_type) VALUES
  ('okd',           'OKD namespace',  'OKD / Kubernetes — квоты и лимиты на уровне namespace', 'prometheus'),
  ('okd_container', 'OKD контейнеры', 'OKD / Kubernetes — контейнеры в кластере',             'prometheus'),
  ('vm',            'VM',             'Виртуальная машина (Node Exporter)',                    'prometheus'),
  ('docker',        'Docker',         'Docker-контейнер (cAdvisor / Prometheus или Docker API)', 'prometheus'),
  ('keycloak',      'Keycloak',       'Keycloak метрики уровня продукт+контур',               'keycloak')
ON CONFLICT (code) DO UPDATE
  SET name = EXCLUDED.name,
      description = EXCLUDED.description,
      default_handler_type = EXCLUDED.default_handler_type;

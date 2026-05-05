-- fill_data.sql — демо/локальные данные (объекты) для InfraAdvisor.
-- Схема и справочники накатывает Flyway при старте приложения; этот файл в docker compose
-- подключается профилем `docker` после миграций (см. application-docker.yml).
--
-- Ручной запуск (если БД уже есть и миграции применены):
--   psql -v ON_ERROR_STOP=1 -h HOST -U USER -d DB -f scripts/fill_data.sql

INSERT INTO product (code, name, description) VALUES
  ('SNP', 'Формирование единого объемного плана', NULL)
ON CONFLICT (code) DO NOTHING;

-- Контейнеры продукта (коды как в кластере); лимиты CPU/RAM — только из метрик.
INSERT INTO container (product_id, code, name)
SELECT
  p.id,
  v.code,
  v.name
FROM product p
CROSS JOIN (
  VALUES
    ('aggregation', 'Aggregation'),
    ('bff', 'BFF'),
    ('blackbox-exporter', 'Blackbox exporter'),
    ('ch-migration-handler', 'CH migration handler'),
    ('data', 'Data'),
    ('datax-lc-back', 'DataX LC back'),
    ('datax-lc-back-celery', 'DataX LC back Celery'),
    ('delta', 'Delta'),
    ('elasticconn', 'Elasticconn'),
    ('front', 'Front'),
    ('history', 'History'),
    ('integration', 'Integration'),
    ('lock', 'Lock'),
    ('logstash', 'Logstash'),
    ('metadata', 'Metadata'),
    ('metrics', 'Metrics'),
    ('migration', 'Migration'),
    ('network-multitool', 'Network multitool'),
    ('prometheus-postgres-exporter', 'Postgres exporter'),
    ('redis', 'Redis'),
    ('scp-platform', 'SCP platform'),
    ('scp-shell', 'SCP Shell'),
    ('security', 'Security'),
    ('sentinel', 'Redis Sentinel'),
    ('sql-exporter', 'SQL exporter'),
    ('sre-jaeger-agent', 'SRE Jaeger agent'),
    ('user', 'User'),
    ('workflow', 'Workflow')
) AS v(code, name)
WHERE p.code = 'SNP'
ON CONFLICT (product_id, code) DO UPDATE SET name = EXCLUDED.name;

-- PEC: Keycloak realm; namespace и ВМ — в `okd` / `virtual_machine`
INSERT INTO product_environment
  (product_id, environment_id, keycloak_realm)
SELECT
  p.id,
  e.id,
  CASE e.code
    WHEN 'dev' THEN 'inplan-dev'
    WHEN 'test' THEN 'inplan-test'
    ELSE NULL
  END
FROM product p
CROSS JOIN environment e
WHERE p.code = 'SNP'
  AND e.code IN ('dev', 'test', 'preprod', 'prod')
ON CONFLICT (product_id, environment_id) DO UPDATE
  SET keycloak_realm = EXCLUDED.keycloak_realm;

INSERT INTO okd (product_environment_id, namespace)
SELECT pec.id,
       CASE e.code
         WHEN 'dev' THEN 'inplan-dev'
         WHEN 'test' THEN 'inplan-test'
       END
FROM product_environment pec
JOIN environment e ON e.id = pec.environment_id
JOIN product p ON p.id = pec.product_id
WHERE p.code = 'SNP' AND e.code IN ('dev', 'test')
ON CONFLICT (product_environment_id) DO UPDATE SET namespace = EXCLUDED.namespace;

-- ВМ: разбор исходных «vm_namespace»-списков (host|ip через запятую)
INSERT INTO virtual_machine (product_environment_id, host_name, ip)
SELECT
  pec.id,
  nullif(btrim(split_part(t.token, '|', 1)), ''),
  nullif(btrim(split_part(t.token, '|', 2)), '')
FROM product_environment pec
JOIN product p ON p.id = pec.product_id
JOIN environment e ON e.id = pec.environment_id
CROSS JOIN LATERAL unnest(
  string_to_array(
    CASE e.code
      WHEN 'dev' THEN
        'nl-sd-snp-ad1|,nl-sd-snp-af1|,nl-sd-snp-ap1|,nl-sd-snp-ap2|,nl-sd-snp-ap3|,nl-sd-snp-ap4|,nl-sd-snp-ap5|,nl-sd-snp-ap8|,nl-sd-snp-db1|,nl-sd-snp-db2|,nl-sd-snp-db3|'
      WHEN 'test' THEN
        'nl-st-snp-af1|,nl-st-snp-ap1|,nl-st-snp-ad1|,nl-st-snp-ap2|,nl-st-snp-ap3|,nl-st-snp-ap4|,nl-st-snp-ap5|,nl-st-snp-ap7|,nl-st-snp-ap8|,nl-st-snp-db3|,nl-st-snp-db6|,nl-st-snp-db8|,nl-st-snp-db9|'
    END, ','
  )
) AS t(token)
WHERE p.code = 'SNP'
  AND e.code IN ('dev', 'test')
  AND t.token IS NOT NULL AND t.token != ''
  AND NOT EXISTS (
    SELECT 1
    FROM virtual_machine vmx
    WHERE vmx.product_environment_id = pec.id
      AND vmx.host_name IS NOT DISTINCT FROM nullif(btrim(split_part(t.token, '|', 1)), '')
      AND vmx.ip IS NOT DISTINCT FROM nullif(btrim(split_part(t.token, '|', 2)), ''));

-- okd_pod: привязка контейнера к OKD (dev / test).
INSERT INTO okd_pod (okd_id, container_id)
SELECT o.id, s.id
FROM okd o
JOIN product_environment pec ON pec.id = o.product_environment_id
JOIN environment e ON e.id = pec.environment_id
JOIN product p ON p.id = pec.product_id
CROSS JOIN (
  VALUES
    ('aggregation'),
    ('bff'),
    ('blackbox-exporter'),
    ('ch-migration-handler'),
    ('data'),
    ('delta'),
    ('elasticconn'),
    ('history'),
    ('integration'),
    ('lock'),
    ('logstash'),
    ('metadata'),
    ('metrics'),
    ('migration'),
    ('prometheus-postgres-exporter'),
    ('redis'),
    ('scp-shell'),
    ('security'),
    ('sentinel'),
    ('sql-exporter'),
    ('sre-jaeger-agent'),
    ('user'),
    ('workflow')
) AS v(code)
JOIN container s ON s.product_id = p.id AND s.code = v.code
WHERE p.code = 'SNP' AND e.code = 'dev'
ON CONFLICT (okd_id, container_id) DO NOTHING;

INSERT INTO okd_pod (okd_id, container_id)
SELECT o.id, s.id
FROM okd o
JOIN product_environment pec ON pec.id = o.product_environment_id
JOIN environment e ON e.id = pec.environment_id
JOIN product p ON p.id = pec.product_id
CROSS JOIN (
  VALUES
    ('aggregation'),
    ('bff'),
    ('blackbox-exporter'),
    ('ch-migration-handler'),
    ('data'),
    ('datax-lc-back'),
    ('datax-lc-back-celery'),
    ('delta'),
    ('elasticconn'),
    ('front'),
    ('history'),
    ('integration'),
    ('lock'),
    ('logstash'),
    ('metadata'),
    ('metrics'),
    ('migration'),
    ('network-multitool'),
    ('prometheus-postgres-exporter'),
    ('redis'),
    ('scp-platform'),
    ('scp-shell'),
    ('security'),
    ('sentinel'),
    ('sql-exporter'),
    ('user'),
    ('workflow')
) AS v(code)
JOIN container s ON s.product_id = p.id AND s.code = v.code
WHERE p.code = 'SNP' AND e.code = 'test'
ON CONFLICT (okd_id, container_id) DO NOTHING;

-- Цели сбора для таблицы metrics (по одной строке на носитель / тип).
INSERT INTO collect_target (infra_type, container_id, virtual_machine_id, okd_id)
SELECT 'okd_container', op.container_id, NULL, op.okd_id
FROM okd_pod op
WHERE NOT EXISTS (
  SELECT 1 FROM collect_target t
  WHERE t.infra_type = 'okd_container' AND t.okd_id = op.okd_id AND t.container_id = op.container_id
);

INSERT INTO collect_target (infra_type, container_id, virtual_machine_id, okd_id)
SELECT 'okd', NULL, NULL, o.id
FROM okd o
WHERE NOT EXISTS (SELECT 1 FROM collect_target t WHERE t.okd_id = o.id);

INSERT INTO collect_target (infra_type, container_id, virtual_machine_id, okd_id)
SELECT 'vm', NULL, v.id, NULL
FROM virtual_machine v
WHERE NOT EXISTS (
  SELECT 1 FROM collect_target t WHERE t.virtual_machine_id = v.id
);

INSERT INTO product_env_metric_config (product_environment_id, metric_id, enabled, request_data)
SELECT pec.id, mc.id, true, NULL
FROM product_environment pec
JOIN product pr ON pr.id = pec.product_id
JOIN metric_catalog mc ON mc.infra_type = 'keycloak'
WHERE pr.code = 'SNP'
ON CONFLICT (product_environment_id, metric_id) DO UPDATE
  SET enabled = EXCLUDED.enabled,
      request_data = EXCLUDED.request_data;

-- Включённые конфиги Prometheus для планового сборщика (GET /collector/tasks, POST /collector/run-scheduled).
-- Без этих строк есть collect_target, но список задач пустой.
INSERT INTO okd_collect_config (okd_id, metric_id, handler_type, request_data, interval_sec, enabled)
SELECT o.id, mc.id, mc.handler_type, NULL::jsonb, 3600, true
FROM okd o
JOIN metric_catalog mc
  ON mc.infra_type = 'okd'
 AND mc.handler_type = 'prometheus'
ON CONFLICT (okd_id, metric_id) DO UPDATE
  SET enabled = EXCLUDED.enabled,
      handler_type = EXCLUDED.handler_type,
      request_data = EXCLUDED.request_data,
      interval_sec = EXCLUDED.interval_sec;

INSERT INTO virtual_machine_collect_config (virtual_machine_id, metric_id, handler_type, request_data, interval_sec, enabled)
SELECT v.id, mc.id, mc.handler_type, NULL::jsonb, 3600, true
FROM virtual_machine v
JOIN metric_catalog mc
  ON mc.infra_type = 'vm'
 AND mc.handler_type = 'prometheus'
ON CONFLICT (virtual_machine_id, metric_id) DO UPDATE
  SET enabled = EXCLUDED.enabled,
      handler_type = EXCLUDED.handler_type,
      request_data = EXCLUDED.request_data,
      interval_sec = EXCLUDED.interval_sec;

-- DISTINCT: один и тот же container_id может быть в okd_pod у dev и test — иначе дубликаты (metric_id, container_id)
-- и Postgres: «ON CONFLICT DO UPDATE cannot affect row a second time».
INSERT INTO container_collect_config (metric_id, container_id, handler_type, request_data, interval_sec, enabled)
SELECT DISTINCT mc.id, c.id, mc.handler_type, NULL::jsonb, 3600, true
FROM container c
JOIN okd_pod op ON op.container_id = c.id
JOIN metric_catalog mc
  ON mc.infra_type = 'okd_container'
 AND mc.handler_type = 'prometheus'
ON CONFLICT (metric_id, container_id) DO UPDATE
  SET enabled = EXCLUDED.enabled,
      handler_type = EXCLUDED.handler_type,
      request_data = EXCLUDED.request_data,
      interval_sec = EXCLUDED.interval_sec;


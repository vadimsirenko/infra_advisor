-- Тестовые данные для интеграционных тестов (InfraAdvisor).
-- Запускается из PostgresIntegrationTestBase ПОСЛЕ того, как Spring накатил Flyway (миграции `db/migration/V*.sql`).
--
-- Цели:
-- - достаточно объектов/целей сбора;
-- - автогенерация рядов metrics за 30 дней.
INSERT INTO product (code, name, description) VALUES
  ('SNP', 'Формирование единого объемного плана', NULL);

-- Сделаем небольшой список контейнеров (минимум для тестов) — этого достаточно.
INSERT INTO container (product_id, code, name)
SELECT p.id, v.code, v.name
FROM product p
CROSS JOIN (
  VALUES
    ('bff', 'BFF'),
    ('aggregation', 'Aggregation'),
    ('svc-a', 'svc-a'),
    ('svc-b', 'svc-b')
) AS v(code, name)
WHERE p.code = 'SNP'
ON CONFLICT (product_id, code) DO UPDATE SET name = EXCLUDED.name;

INSERT INTO product_environment (product_id, environment_id, keycloak_realm)
SELECT p.id, e.id, 'inplan-' || e.code
FROM product p
JOIN environment e ON e.code IN ('dev', 'test')
WHERE p.code = 'SNP'
ON CONFLICT (product_id, environment_id) DO UPDATE SET keycloak_realm = EXCLUDED.keycloak_realm;

INSERT INTO okd (product_environment_id, namespace)
SELECT pec.id, 'ns-' || e.code
FROM product_environment pec
JOIN product p ON p.id = pec.product_id
JOIN environment e ON e.id = pec.environment_id
WHERE p.code = 'SNP' AND e.code IN ('dev', 'test')
ON CONFLICT (product_environment_id) DO UPDATE SET namespace = EXCLUDED.namespace;

INSERT INTO virtual_machine (product_environment_id, host_name, ip)
SELECT pec.id, 'vm-' || e.code, NULL
FROM product_environment pec
JOIN product p ON p.id = pec.product_id
JOIN environment e ON e.id = pec.environment_id
WHERE p.code = 'SNP' AND e.code IN ('dev', 'test');

-- Тэги объектов (Flyway V30 backfill выполняется до сида — привязываем здесь)
INSERT INTO virtual_machine_tag (virtual_machine_id, tag_id)
SELECT vm.id, (SELECT t.id FROM tag t WHERE t.code = 'linux')
FROM virtual_machine vm
ON CONFLICT DO NOTHING;

INSERT INTO okd_tag (okd_id, tag_id)
SELECT o.id, (SELECT t.id FROM tag t WHERE t.code = 'okd')
FROM okd o
ON CONFLICT DO NOTHING;

INSERT INTO container_tag (container_id, tag_id)
SELECT c.id, (SELECT t.id FROM tag t WHERE t.code = 'container')
FROM container c
ON CONFLICT DO NOTHING;

INSERT INTO okd_collect_config (okd_id, metric_id, handler_type, request_data, interval_sec, enabled)
SELECT o.id, mc.id, mc.handler_type, NULL, 3600, true
FROM okd o
JOIN metric_catalog mc
  ON mc.infra_type = 'okd'
 AND mc.handler_type = 'prometheus'
 AND mc.code <> 'FIND_CONTAINERS'
ON CONFLICT ON CONSTRAINT okd_collect_config_okd_metric_key DO NOTHING;

INSERT INTO virtual_machine_collect_config (virtual_machine_id, metric_id, handler_type, request_data, interval_sec, enabled)
SELECT v.id, mc.id, mc.handler_type, NULL, 3600, true
FROM virtual_machine v
JOIN metric_catalog mc
  ON mc.infra_type = 'vm'
 AND mc.handler_type = 'prometheus'
ON CONFLICT ON CONSTRAINT vm_collect_config_vm_metric_key DO NOTHING;

-- Привязка контейнеров к okd (dev) — чтобы появился okd_container collect_target
INSERT INTO okd_pod (okd_id, container_id, replic_count)
SELECT o.id, c.id, 1
FROM okd o
JOIN product_environment pec ON pec.id = o.product_environment_id
JOIN environment e ON e.id = pec.environment_id
JOIN product p ON p.id = pec.product_id
JOIN container c ON c.product_id = p.id AND c.code IN ('bff', 'aggregation', 'svc-a')
WHERE p.code='SNP' AND e.code='dev'
ON CONFLICT (okd_id, container_id) DO UPDATE SET replic_count = EXCLUDED.replic_count;

-- Цели сбора
INSERT INTO collect_target (infra_type, container_id, virtual_machine_id, okd_id)
SELECT 'okd_container', op.container_id, NULL, op.okd_id
FROM okd_pod op
WHERE NOT EXISTS (
  SELECT 1 FROM collect_target t
  WHERE t.infra_type='okd_container' AND t.okd_id=op.okd_id AND t.container_id=op.container_id
);

INSERT INTO collect_target (infra_type, container_id, virtual_machine_id, okd_id)
SELECT 'okd', NULL, NULL, o.id
FROM okd o
WHERE NOT EXISTS (SELECT 1 FROM collect_target t WHERE t.infra_type='okd' AND t.okd_id=o.id);

INSERT INTO collect_target (infra_type, container_id, virtual_machine_id, okd_id)
SELECT 'vm', NULL, v.id, NULL
FROM virtual_machine v
WHERE NOT EXISTS (SELECT 1 FROM collect_target t WHERE t.infra_type='vm' AND t.virtual_machine_id=v.id);

-- Collect configs for containers: needed for AnalysisService (infer infra_type and /analyze filtering).
INSERT INTO container_collect_config (metric_id, container_id, handler_type, request_data, interval_sec, enabled)
SELECT mc.id, c.id, mc.handler_type, NULL, 60, true
FROM container c
JOIN okd_pod op ON op.container_id = c.id
JOIN metric_catalog mc
  ON mc.infra_type = 'okd_container'
 AND mc.handler_type = 'prometheus'
WHERE mc.code <> 'FIND_CONTAINERS'
ON CONFLICT (metric_id, container_id) DO UPDATE
  SET enabled = EXCLUDED.enabled,
      handler_type = EXCLUDED.handler_type,
      request_data = EXCLUDED.request_data,
      interval_sec = EXCLUDED.interval_sec;

-- Keycloak метрики включены для PEC
INSERT INTO product_env_metric_config (product_environment_id, metric_id, enabled, request_data)
SELECT pec.id, mc.id, true, NULL
FROM product_environment pec
JOIN product pr ON pr.id = pec.product_id
JOIN metric_catalog mc ON mc.infra_type = 'keycloak'
WHERE pr.code = 'SNP'
ON CONFLICT (product_environment_id, metric_id) DO UPDATE
  SET enabled = EXCLUDED.enabled,
      request_data = EXCLUDED.request_data;

-- 2) Автогенерация метрик: создаём фоновые точки для всех collect_target × metric_catalog (Prometheus),
-- чтобы UI/эндпоинты и "пустые" сценарии работали на непрерывных рядах.
-- Правила и граничные сценарии в тестах всё равно выставляют целевые значения поверх.

WITH days AS (
  SELECT (CURRENT_DATE - offs)::date AS d
  FROM generate_series(0, 29) AS offs
),
enabled_pairs AS (
  SELECT ct.id AS collect_target_id,
         mc.id AS metric_id,
         ct.infra_type,
         mc.code,
         c.code AS container_code,
         v.host_name AS vm_host,
         o.namespace AS okd_namespace
  FROM collect_target ct
  LEFT JOIN container c ON c.id = ct.container_id
  LEFT JOIN virtual_machine v ON v.id = ct.virtual_machine_id
  LEFT JOIN okd o ON o.id = ct.okd_id
  JOIN metric_catalog mc
    ON mc.infra_type = ct.infra_type
   AND mc.handler_type = 'prometheus'
   AND mc.code <> 'FIND_CONTAINERS'
),
gen AS (
  SELECT
    days.d AS metric_date,
    (days.d::timestamp at time zone 'UTC') AS ts,
    p.collect_target_id,
    p.metric_id,
    -- Управляемая генерация для тестов:
    -- 1) гарантируем, что КАЖДОЕ правило имеет объект, на котором оно срабатывает
    -- 2) гарантируем, что есть объекты, где НЕ срабатывает ни одно правило
    --
    -- Контейнеры OKD (okd_container):
    -- - bff: "hot" — срабатывают high CPU/RAM + throttle + restarts (НЕ срабатывает low-consumption)
    -- - aggregation: "low" — срабатывает low-consumption (НЕ срабатывают high/throttle/restarts)
    -- - svc-a: "ok" — не срабатывает ни одно контейнерное правило
    --
    -- VM:
    -- - vm-dev: "bad" — срабатывают все VM-правила
    -- - vm-test: "ok"  — не срабатывает ни одно VM-правило
    CASE
      WHEN p.infra_type = 'okd_container' AND p.container_code = 'bff' THEN
        CASE p.code
          WHEN 'CPU_LIMITS'   THEN 10.0
          WHEN 'CPU_USAGE'    THEN 9.1      -- 9.1/10 = 0.91 > 0.85
          WHEN 'RAM_LIMITS'   THEN 100.0
          WHEN 'RAM_USAGE'    THEN 91.0     -- 91/100 = 0.91 > 0.85
          WHEN 'CPU_THROTTLE' THEN 0.2      -- > 0.1
          WHEN 'RESTARTS'     THEN 1.0      -- > 0.5
          ELSE ((p.collect_target_id * 1000 + p.metric_id * 13 + extract(day from days.d)::int) % 100)::double precision / 10.0
        END

      WHEN p.infra_type = 'okd_container' AND p.container_code = 'aggregation' THEN
        CASE p.code
          WHEN 'CPU_LIMITS'   THEN 10.0
          WHEN 'CPU_USAGE'    THEN 1.0      -- 0.10 < 0.20
          WHEN 'RAM_LIMITS'   THEN 100.0
          WHEN 'RAM_USAGE'    THEN 10.0     -- 0.10 < 0.20
          WHEN 'CPU_THROTTLE' THEN 0.0
          WHEN 'RESTARTS'     THEN 0.0
          ELSE ((p.collect_target_id * 1000 + p.metric_id * 13 + extract(day from days.d)::int) % 100)::double precision / 10.0
        END

      WHEN p.infra_type = 'okd_container' AND p.container_code = 'svc-a' THEN
        CASE p.code
          WHEN 'CPU_LIMITS'   THEN 10.0
          WHEN 'CPU_USAGE'    THEN 5.0      -- 0.50: не high и не low
          WHEN 'RAM_LIMITS'   THEN 100.0
          WHEN 'RAM_USAGE'    THEN 50.0     -- 0.50: не high и не low
          WHEN 'CPU_THROTTLE' THEN 0.05     -- <= 0.1
          WHEN 'RESTARTS'     THEN 0.0      -- <= 0.5
          ELSE ((p.collect_target_id * 1000 + p.metric_id * 13 + extract(day from days.d)::int) % 100)::double precision / 10.0
        END

      WHEN p.infra_type = 'vm' AND p.vm_host = 'vm-dev' THEN
        CASE p.code
          WHEN 'VM_MEM_TOTAL' THEN 100.0
          WHEN 'VM_MEM_AVAIL' THEN 5.0      -- 0.05 < 0.10
          WHEN 'VM_SWAP_OUT'  THEN 0.1      -- > 0
          WHEN 'VM_CPU_STEAL' THEN 0.02     -- > 0.01
          ELSE ((p.collect_target_id * 1000 + p.metric_id * 13 + extract(day from days.d)::int) % 100)::double precision / 10.0
        END

      WHEN p.infra_type = 'vm' AND p.vm_host = 'vm-test' THEN
        CASE p.code
          WHEN 'VM_MEM_TOTAL' THEN 100.0
          WHEN 'VM_MEM_AVAIL' THEN 50.0     -- 0.50 >= 0.10
          WHEN 'VM_SWAP_OUT'  THEN 0.0
          WHEN 'VM_CPU_STEAL' THEN 0.0
          ELSE ((p.collect_target_id * 1000 + p.metric_id * 13 + extract(day from days.d)::int) % 100)::double precision / 10.0
        END

      -- OKD namespace (okd):
      -- - ns-dev: "bad" — квота близка к hard (под будущие правила used/hard)
      -- - ns-test: "ok" — есть запас до hard
      WHEN p.infra_type = 'okd' AND p.okd_namespace = 'ns-dev' THEN
        CASE p.code
          WHEN 'NS_QUOTA_CPU_HARD' THEN 100.0
          WHEN 'NS_QUOTA_CPU_USED' THEN 95.0
          WHEN 'NS_QUOTA_MEM_HARD' THEN 1000.0
          WHEN 'NS_QUOTA_MEM_USED' THEN 950.0
          ELSE ((p.collect_target_id * 1000 + p.metric_id * 13 + extract(day from days.d)::int) % 100)::double precision / 10.0
        END

      WHEN p.infra_type = 'okd' AND p.okd_namespace = 'ns-test' THEN
        CASE p.code
          WHEN 'NS_QUOTA_CPU_HARD' THEN 100.0
          WHEN 'NS_QUOTA_CPU_USED' THEN 50.0
          WHEN 'NS_QUOTA_MEM_HARD' THEN 1000.0
          WHEN 'NS_QUOTA_MEM_USED' THEN 500.0
          ELSE ((p.collect_target_id * 1000 + p.metric_id * 13 + extract(day from days.d)::int) % 100)::double precision / 10.0
        END

      ELSE
        ((p.collect_target_id * 1000 + p.metric_id * 13 + extract(day from days.d)::int) % 100)::double precision / 10.0
    END AS value
  FROM days
  JOIN enabled_pairs p ON true
)
INSERT INTO metrics(metric_date, ts, collect_target_id, metric_id, value)
SELECT metric_date, ts, collect_target_id, metric_id, value
FROM gen
ON CONFLICT (metric_date, collect_target_id, metric_id)
DO UPDATE SET value = EXCLUDED.value, ts = EXCLUDED.ts;

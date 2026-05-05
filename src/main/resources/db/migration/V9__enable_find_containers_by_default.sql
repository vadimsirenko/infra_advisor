-- Включаем спец-метрику discovery FIND_CONTAINERS по умолчанию.
--
-- Зачем:
-- - FIND_CONTAINERS нужна для автодискавери контейнеров/okd_pod по namespace (см. OkdContainerDiscoveryService).
-- - Если она не включена в okd_collect_config, плановый сборщик не запустит discovery и список контейнеров
--   не будет обновляться автоматически.

-- 1) Для уже существующих OKD: добавить отсутствующие okd_collect_config для FIND_CONTAINERS.
INSERT INTO okd_collect_config (okd_id, metric_id, handler_type, request_data, interval_sec, enabled)
SELECT o.id, mc.id, mc.handler_type, NULL::jsonb, 3600, true
FROM okd o
JOIN metric_catalog mc
  ON mc.infra_type = 'okd'
 AND mc.handler_type = 'prometheus'
 AND mc.code = 'FIND_CONTAINERS'
WHERE NOT EXISTS (
  SELECT 1 FROM okd_collect_config occ
  WHERE occ.okd_id = o.id AND occ.metric_id = mc.id
);

-- 2) Обновить функцию импорта CSV: при импорте OKD сразу создаём okd_collect_config и для FIND_CONTAINERS.
--    Это безопасно: CREATE OR REPLACE не трогает права и внешние зависимости.
CREATE OR REPLACE FUNCTION infra_apply_csv_import(p_payload jsonb)
RETURNS jsonb
LANGUAGE plpgsql
SET search_path TO public
AS $fn$
DECLARE
  v_created_products   int := 0;
  v_created_pec        int := 0;
  v_created_okd        int := 0;
  v_created_vm         int := 0;
  v_skipped_okd        int := 0;
  v_skipped_vm         int := 0;
  v_vm_candidates      int := 0;
  r_okd                record;
  v_pe_id              int;
  v_db_ns              text;
BEGIN
  IF coalesce((p_payload->>'version')::int, 0) <> 1 THEN
    RAISE EXCEPTION 'infra_apply_csv_import: ожидается payload.version = 1';
  END IF;

  -- 1) Продукты: вставка только если нет строки с тем же lower(code); существующие не обновляем.
  WITH data AS (
    SELECT DISTINCT ON (lower(trim(pr->>'code')))
      trim(pr->>'code')  AS code,
      trim(pr->>'name')  AS name
    FROM jsonb_array_elements(coalesce(p_payload->'products', '[]'::jsonb)) pr
    WHERE length(trim(pr->>'code')) > 0
    ORDER BY lower(trim(pr->>'code')), trim(pr->>'code')
  ),
  ins AS (
    INSERT INTO product (code, name, description)
    SELECT d.code, d.name, NULL
    FROM data d
    WHERE NOT EXISTS (SELECT 1 FROM product p WHERE lower(p.code) = lower(d.code))
    RETURNING 1
  )
  SELECT count(*)::int INTO v_created_products FROM ins;

  -- 2) Контуры приложения (product_environment)
  WITH pec_src AS (
    SELECT DISTINCT ON (lower(trim(e->>'product_code')) || '|' || lower(trim(e->>'environment_code')))
      trim(e->>'product_code')     AS product_code,
      trim(e->>'environment_code') AS environment_code
    FROM jsonb_array_elements(coalesce(p_payload->'pecs', '[]'::jsonb)) e
    WHERE length(trim(e->>'product_code')) > 0
      AND length(trim(e->>'environment_code')) > 0
    ORDER BY lower(trim(e->>'product_code')) || '|' || lower(trim(e->>'environment_code'))
  ),
  pec_map AS (
    SELECT
      pr.id AS product_id,
      env.id AS environment_id
    FROM pec_src s
    JOIN product pr ON lower(pr.code) = lower(s.product_code)
    JOIN environment env ON lower(env.code) = lower(s.environment_code)
  ),
  ins AS (
    INSERT INTO product_environment (product_id, environment_id, keycloak_realm, okd_namespace_alias)
    SELECT pm.product_id, pm.environment_id, NULL, NULL
    FROM pec_map pm
    WHERE NOT EXISTS (
      SELECT 1 FROM product_environment pe
      WHERE pe.product_id = pm.product_id AND pe.environment_id = pm.environment_id
    )
    RETURNING 1
  )
  SELECT count(*)::int INTO v_created_pec FROM ins;

  -- 3) OKD: один namespace на PEC (идемпотентно).
  FOR r_okd IN
    SELECT
      pe.id  AS pe_id,
      trim(e->>'okd_namespace') AS ns
    FROM jsonb_array_elements(coalesce(p_payload->'pecs', '[]'::jsonb)) e
    JOIN product pr ON lower(pr.code) = lower(trim(e->>'product_code'))
    JOIN environment env ON lower(env.code) = lower(trim(e->>'environment_code'))
    JOIN product_environment pe ON pe.product_id = pr.id AND pe.environment_id = env.id
    WHERE length(trim(e->>'okd_namespace')) > 0
  LOOP
    v_pe_id := r_okd.pe_id;

    SELECT o.namespace INTO v_db_ns
    FROM okd o
    WHERE o.product_environment_id = v_pe_id
    LIMIT 1;

    IF v_db_ns IS NULL THEN
      INSERT INTO okd (product_environment_id, namespace)
      VALUES (v_pe_id, r_okd.ns)
      ON CONFLICT (product_environment_id) DO NOTHING;

      -- ROW_COUNT нужно забирать отдельной командой: в GET DIAGNOSTICS нельзя писать выражение.
      GET DIAGNOSTICS v_vm_candidates = ROW_COUNT;
      v_created_okd := v_created_okd + v_vm_candidates;
    ELSE
      IF lower(trim(v_db_ns)) <> lower(trim(r_okd.ns)) THEN
        RAISE EXCEPTION 'infra_apply_csv_import: конфликт OKD для PEC id=%: в БД namespace «%», в файле «%»',
          v_pe_id, v_db_ns, r_okd.ns;
      END IF;
      v_skipped_okd := v_skipped_okd + 1;
    END IF;
  END LOOP;

  -- 4) VM: по hostname, idempotent.
  WITH vm_src AS (
    SELECT DISTINCT ON (lower(trim(elem->>'product_code')) || '|' || lower(trim(elem->>'environment_code')) || '|' || lower(trim(vm_elem->>'host_name')))
      trim(elem->>'product_code')     AS product_code,
      trim(elem->>'environment_code') AS environment_code,
      trim(vm_elem->>'host_name')     AS host_name
    FROM jsonb_array_elements(coalesce(p_payload->'pecs', '[]'::jsonb)) elem
    CROSS JOIN LATERAL jsonb_array_elements(coalesce(elem->'vms', '[]'::jsonb)) vm_elem
    WHERE length(trim(elem->>'product_code')) > 0
      AND length(trim(elem->>'environment_code')) > 0
      AND length(trim(vm_elem->>'host_name')) > 0
    ORDER BY lower(trim(elem->>'product_code')) || '|' || lower(trim(elem->>'environment_code')) || '|' || lower(trim(vm_elem->>'host_name'))
  ),
  vm_map AS (
    SELECT pe.id AS pe_id, s.host_name
    FROM vm_src s
    JOIN product pr ON lower(pr.code) = lower(s.product_code)
    JOIN environment env ON lower(env.code) = lower(s.environment_code)
    JOIN product_environment pe ON pe.product_id = pr.id AND pe.environment_id = env.id
  ),
  ins AS (
    INSERT INTO virtual_machine (product_environment_id, host_name, ip)
    SELECT m.pe_id, m.host_name, NULL
    FROM vm_map m
    WHERE NOT EXISTS (
      SELECT 1 FROM virtual_machine v
      WHERE v.product_environment_id = m.pe_id
        AND lower(v.host_name) = lower(m.host_name)
    )
    RETURNING 1
  )
  SELECT count(*)::int INTO v_created_vm FROM ins;

  -- 5) collect_target и конфиги метрик для OKD/VM.
  INSERT INTO collect_target (infra_type, okd_id)
  SELECT 'okd', o.id
  FROM jsonb_array_elements(coalesce(p_payload->'pecs', '[]'::jsonb)) elem
  JOIN product pr ON lower(pr.code) = lower(trim(elem->>'product_code'))
  JOIN environment env ON lower(env.code) = lower(trim(elem->>'environment_code'))
  JOIN product_environment pe ON pe.product_id = pr.id AND pe.environment_id = env.id
  JOIN okd o ON o.product_environment_id = pe.id
  WHERE length(trim(elem->>'okd_namespace')) > 0
    AND NOT EXISTS (
        SELECT 1
        FROM collect_target ct
        WHERE ct.infra_type = 'okd'
          AND ct.okd_id = o.id);

  INSERT INTO okd_collect_config (okd_id, metric_id, handler_type, request_data, interval_sec, enabled)
  SELECT o.id, mc.id, mc.handler_type, NULL::jsonb, 3600, true
  FROM (
    SELECT DISTINCT o.id
    FROM jsonb_array_elements(coalesce(p_payload->'pecs', '[]'::jsonb)) elem
    JOIN product pr ON lower(pr.code) = lower(trim(elem->>'product_code'))
    JOIN environment env ON lower(env.code) = lower(trim(elem->>'environment_code'))
    JOIN product_environment pe ON pe.product_id = pr.id AND pe.environment_id = env.id
    JOIN okd o ON o.product_environment_id = pe.id
    WHERE length(trim(elem->>'okd_namespace')) > 0
  ) o
  JOIN metric_catalog mc
    ON mc.infra_type = 'okd'
   AND mc.handler_type = 'prometheus'
  ON CONFLICT ON CONSTRAINT okd_collect_config_okd_metric_key DO NOTHING;

  WITH vm_targets AS (
    SELECT DISTINCT v.id AS vm_id
    FROM jsonb_array_elements(coalesce(p_payload->'pecs', '[]'::jsonb)) elem
    JOIN product pr ON lower(pr.code) = lower(trim(elem->>'product_code'))
    JOIN environment env ON lower(env.code) = lower(trim(elem->>'environment_code'))
    JOIN product_environment pe ON pe.product_id = pr.id AND pe.environment_id = env.id
    CROSS JOIN LATERAL jsonb_array_elements(coalesce(elem->'vms', '[]'::jsonb)) vm_elem
    JOIN virtual_machine v
      ON v.product_environment_id = pe.id
     AND lower(v.host_name) = lower(trim(vm_elem->>'host_name'))
    WHERE length(trim(vm_elem->>'host_name')) > 0
  )
  INSERT INTO collect_target (infra_type, virtual_machine_id)
  SELECT 'vm', vt.vm_id
  FROM vm_targets vt
  WHERE NOT EXISTS (
      SELECT 1
      FROM collect_target ct
      WHERE ct.infra_type = 'vm'
        AND ct.virtual_machine_id = vt.vm_id);

  INSERT INTO virtual_machine_collect_config (virtual_machine_id, metric_id, handler_type, request_data, interval_sec, enabled)
  SELECT vt.vm_id, mc.id, mc.handler_type, NULL::jsonb, 3600, true
  FROM (
    SELECT DISTINCT v.id AS vm_id
    FROM jsonb_array_elements(coalesce(p_payload->'pecs', '[]'::jsonb)) elem
    JOIN product pr ON lower(pr.code) = lower(trim(elem->>'product_code'))
    JOIN environment env ON lower(env.code) = lower(trim(elem->>'environment_code'))
    JOIN product_environment pe ON pe.product_id = pr.id AND pe.environment_id = env.id
    CROSS JOIN LATERAL jsonb_array_elements(coalesce(elem->'vms', '[]'::jsonb)) vm_elem
    JOIN virtual_machine v
      ON v.product_environment_id = pe.id
     AND lower(v.host_name) = lower(trim(vm_elem->>'host_name'))
    WHERE length(trim(vm_elem->>'host_name')) > 0
  ) vt
  JOIN metric_catalog mc
    ON mc.infra_type = 'vm'
   AND mc.handler_type = 'prometheus'
  ON CONFLICT ON CONSTRAINT vm_collect_config_vm_metric_key DO NOTHING;

  RETURN jsonb_build_object(
    'created_products', v_created_products,
    'created_pec', v_created_pec,
    'created_okd', v_created_okd,
    'created_vm', v_created_vm,
    'skipped_okd_idempotent', v_skipped_okd,
    'skipped_vm_idempotent', v_skipped_vm
  );
END
$fn$;

COMMENT ON FUNCTION infra_apply_csv_import(jsonb) IS
'Импорт инфраструктуры из JSON (после разбора CSV в приложении): продукты → PEC → OKD → VM → collect_target и конфиги метрик.';


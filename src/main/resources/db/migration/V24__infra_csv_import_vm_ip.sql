-- Обновление infra_apply_csv_import(jsonb): поддержка VM.ip из payload.
--
-- Требование:
-- - CSV экспорт добавляет поле ip (только для VM)
-- - при импорте, если VM уже найдена по host_name (в рамках PEC), обновляем ip из файла
-- - пустая строка в файле = NULL в БД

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
  pec_join AS (
    SELECT pr.id AS product_id, env.id AS environment_id
    FROM pec_src ps
    JOIN product pr ON lower(pr.code) = lower(ps.product_code)
    JOIN environment env ON lower(env.code) = lower(ps.environment_code)
  ),
  ins_pec AS (
    INSERT INTO product_environment (product_id, environment_id, keycloak_realm)
    SELECT pj.product_id, pj.environment_id, NULL
    FROM pec_join pj
    WHERE NOT EXISTS (
        SELECT 1
        FROM product_environment pe
        WHERE pe.product_id = pj.product_id
          AND pe.environment_id = pj.environment_id)
    RETURNING 1
  )
  SELECT count(*)::int INTO v_created_pec FROM ins_pec;

  -- 3) OKD: не более одного на PEC; при совпадении namespace — пропуск, иначе исключение.
  FOR r_okd IN
    SELECT DISTINCT ON (lower(trim(elem->>'product_code')) || '|' || lower(trim(elem->>'environment_code')))
      trim(elem->>'product_code')     AS product_code,
      trim(elem->>'environment_code') AS environment_code,
      trim(elem->>'okd_namespace')    AS okd_namespace
    FROM jsonb_array_elements(coalesce(p_payload->'pecs', '[]'::jsonb)) elem
    WHERE length(trim(elem->>'okd_namespace')) > 0
    ORDER BY lower(trim(elem->>'product_code')) || '|' || lower(trim(elem->>'environment_code'))
  LOOP
    SELECT pe.id
    INTO v_pe_id
    FROM product_environment pe
    JOIN product pr ON pr.id = pe.product_id AND lower(pr.code) = lower(r_okd.product_code)
    JOIN environment env ON env.id = pe.environment_id AND lower(env.code) = lower(r_okd.environment_code)
    LIMIT 1;

    IF v_pe_id IS NULL THEN
      RAISE EXCEPTION 'infra_apply_csv_import: не найден PEC для продукта % и контура %',
        r_okd.product_code, r_okd.environment_code;
    END IF;

    IF EXISTS (SELECT 1 FROM okd o WHERE o.product_environment_id = v_pe_id) THEN
      SELECT o.namespace INTO v_db_ns FROM okd o WHERE o.product_environment_id = v_pe_id LIMIT 1;
      IF lower(v_db_ns) = lower(r_okd.okd_namespace) THEN
        v_skipped_okd := v_skipped_okd + 1;
      ELSE
        RAISE EXCEPTION 'infra_apply_csv_import: конфликт OKD для PEC id=%: в БД namespace «%», в файле «%»',
          v_pe_id, v_db_ns, r_okd.okd_namespace;
      END IF;
    ELSE
      INSERT INTO okd (product_environment_id, namespace) VALUES (v_pe_id, r_okd.okd_namespace);
      v_created_okd := v_created_okd + 1;
    END IF;
  END LOOP;

  -- 4) Виртуальные машины:
  -- - идемпотентность: пара PEC + lower(host_name)
  -- - при совпадении host_name обновляем ip из payload (пусто => NULL)
  WITH expanded AS (
    SELECT pe.id AS pec_id,
           trim(vm->>'host_name') AS host_name,
           nullif(trim(coalesce(vm->>'ip','')), '') AS ip
    FROM jsonb_array_elements(coalesce(p_payload->'pecs', '[]'::jsonb)) elem
    JOIN product pr ON lower(pr.code) = lower(trim(elem->>'product_code'))
    JOIN environment env ON lower(env.code) = lower(trim(elem->>'environment_code'))
    JOIN product_environment pe ON pe.product_id = pr.id AND pe.environment_id = env.id
    CROSS JOIN LATERAL jsonb_array_elements(coalesce(elem->'vms', '[]'::jsonb)) vm
    WHERE length(trim(vm->>'host_name')) > 0
  ),
  candidates AS (
    SELECT DISTINCT ON (pec_id, lower(host_name))
      pec_id,
      host_name,
      ip
    FROM expanded
    ORDER BY pec_id, lower(host_name), host_name
  ),
  ins_vm AS (
    INSERT INTO virtual_machine (product_environment_id, host_name, ip)
    SELECT c.pec_id, c.host_name, c.ip
    FROM candidates c
    WHERE NOT EXISTS (
        SELECT 1
        FROM virtual_machine v
        WHERE v.product_environment_id = c.pec_id
          AND lower(v.host_name) = lower(c.host_name))
    RETURNING 1
  ),
  upd_vm AS (
    UPDATE virtual_machine v
    SET ip = c.ip
    FROM candidates c
    WHERE v.product_environment_id = c.pec_id
      AND lower(v.host_name) = lower(c.host_name)
  )
  SELECT
      (SELECT count(*)::int FROM candidates),
      (SELECT count(*)::int FROM ins_vm)
  INTO v_vm_candidates, v_created_vm;

  v_skipped_vm := greatest(v_vm_candidates - v_created_vm, 0);

  -- 5) Цели сбора и конфиги Prometheus (как OkdVmMetricCollectService.init*)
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
   AND mc.code <> 'FIND_CONTAINERS'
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
      'skipped_vm_idempotent', v_skipped_vm);
END;
$fn$;


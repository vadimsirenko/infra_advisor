-- Экспорт/импорт "кастомных" шаблонов сбора метрик через функции Postgres.
-- Цель: переносить request_data целиком (в т.ч. response_parse), а не только поле query.

CREATE OR REPLACE FUNCTION ia_csv_cell(p text)
RETURNS text
LANGUAGE sql
IMMUTABLE
AS $$
SELECT
  CASE
    WHEN p IS NULL THEN ''
    WHEN p ~ '[;"\n\r]' THEN '"' || replace(p, '"', '""') || '"'
    ELSE p
  END
$$;

CREATE OR REPLACE FUNCTION ia_collect_templates_export_csv()
RETURNS text
LANGUAGE sql
STABLE
SET search_path TO public
AS $$
WITH rows AS (
  -- VM overrides
  SELECT
    p.code AS product_code,
    e.code AS environment_code,
    'vm'::text AS object_type,
    COALESCE(NULLIF(btrim(v.host_name),''), NULLIF(btrim(v.ip),''), ('#' || v.id::text)) AS object_name,
    mc.code AS metric_code,
    (cfg.request_data::text) AS request_data_json
  FROM virtual_machine_collect_config cfg
  JOIN virtual_machine v ON v.id = cfg.virtual_machine_id
  JOIN product_environment pe ON pe.id = v.product_environment_id
  JOIN product p ON p.id = pe.product_id
  JOIN environment e ON e.id = pe.environment_id
  JOIN metric_catalog mc ON mc.id = cfg.metric_id
  WHERE cfg.request_data IS NOT NULL
    AND NULLIF(btrim(cfg.request_data->>'query'), '') IS NOT NULL

  UNION ALL

  -- OKD overrides
  SELECT
    p.code AS product_code,
    e.code AS environment_code,
    'okd'::text AS object_type,
    COALESCE(NULLIF(btrim(o.namespace),''), ('#' || o.id::text)) AS object_name,
    mc.code AS metric_code,
    (cfg.request_data::text) AS request_data_json
  FROM okd_collect_config cfg
  JOIN okd o ON o.id = cfg.okd_id
  JOIN product_environment pe ON pe.id = o.product_environment_id
  JOIN product p ON p.id = pe.product_id
  JOIN environment e ON e.id = pe.environment_id
  JOIN metric_catalog mc ON mc.id = cfg.metric_id
  WHERE cfg.request_data IS NOT NULL
    AND NULLIF(btrim(cfg.request_data->>'query'), '') IS NOT NULL

  UNION ALL

  -- Container overrides (okd_container/docker/keycloak/...)
  SELECT
    p.code AS product_code,
    e.code AS environment_code,
    COALESCE(NULLIF(btrim(mc.infra_type),''), 'container') AS object_type,
    COALESCE(NULLIF(btrim(s.code),''), ('#' || s.id::text)) AS object_name,
    mc.code AS metric_code,
    (cfg.request_data::text) AS request_data_json
  FROM container_collect_config cfg
  JOIN container s ON s.id = cfg.container_id
  JOIN product p ON p.id = s.product_id
  -- Контур для контейнера берём из привязки через OKD: сервис может жить в нескольких контурах,
  -- поэтому для экспорта берём все контуры, где сервис привязан (okd_pod -> okd -> product_environment).
  JOIN okd_pod op ON op.container_id = s.id
  JOIN okd o ON o.id = op.okd_id
  JOIN product_environment pe ON pe.id = o.product_environment_id AND pe.product_id = p.id
  JOIN environment e ON e.id = pe.environment_id
  JOIN metric_catalog mc ON mc.id = cfg.metric_id
  WHERE cfg.request_data IS NOT NULL
    AND NULLIF(btrim(cfg.request_data->>'query'), '') IS NOT NULL
)
SELECT
  'product_code;environment_code;object_type;object_name;metric_code;request_data_json' || E'\n' ||
  COALESCE(
    (
      SELECT string_agg(
        ia_csv_cell(product_code) || ';' ||
        ia_csv_cell(environment_code) || ';' ||
        ia_csv_cell(object_type) || ';' ||
        ia_csv_cell(object_name) || ';' ||
        ia_csv_cell(metric_code) || ';' ||
        ia_csv_cell(request_data_json),
        E'\n'
        ORDER BY product_code, environment_code, object_type, object_name, metric_code
      )
      FROM rows
    ),
    ''
  ) ||
  E'\n'
$$;

CREATE OR REPLACE FUNCTION ia_collect_templates_import_csv(p_csv text)
RETURNS jsonb
LANGUAGE plpgsql
SET search_path TO public
AS $fn$
DECLARE
  v_created int := 0;
  v_updated int := 0;
  v_errors  text[] := ARRAY[]::text[];

  v_lines text[];
  v_i int;
  v_line text;

  v_cols text[];
  v_product_code text;
  v_env_code text;
  v_obj_type text;
  v_obj_name text;
  v_metric_code text;
  v_col6 text;

  v_metric_id int;
  v_vm_id int;
  v_okd_id int;
  v_container_id int;

  v_rd jsonb;
  v_query text;
  v_exists int;

  -- CSV parsing
  ch text;
  in_quotes boolean;
  cur text;
  col_list text[];
  pos int;
BEGIN
  IF p_csv IS NULL OR btrim(p_csv) = '' THEN
    RETURN jsonb_build_object('created', 0, 'updated', 0, 'errors', jsonb_build_array('csv: пусто'));
  END IF;

  v_lines := regexp_split_to_array(p_csv, E'\\r?\\n');
  IF v_lines IS NULL OR array_length(v_lines, 1) IS NULL THEN
    RETURN jsonb_build_object('created', 0, 'updated', 0, 'errors', jsonb_build_array('csv: пустой файл'));
  END IF;

  FOR v_i IN 1..array_length(v_lines, 1) LOOP
    v_line := btrim(COALESCE(v_lines[v_i], ''));
    IF v_line = '' THEN
      CONTINUE;
    END IF;

    -- header
    IF v_i = 1 AND lower(v_line) LIKE '%product_code%' THEN
      CONTINUE;
    END IF;

    -- split CSV line with ';' and quotes
    in_quotes := false;
    cur := '';
    col_list := ARRAY[]::text[];
    pos := 1;
    WHILE pos <= char_length(v_line) LOOP
      ch := substr(v_line, pos, 1);
      IF in_quotes THEN
        IF ch = '"' THEN
          IF pos + 1 <= char_length(v_line) AND substr(v_line, pos + 1, 1) = '"' THEN
            cur := cur || '"';
            pos := pos + 1;
          ELSE
            in_quotes := false;
          END IF;
        ELSE
          cur := cur || ch;
        END IF;
      ELSE
        IF ch = '"' THEN
          in_quotes := true;
        ELSIF ch = ';' THEN
          col_list := array_append(col_list, cur);
          cur := '';
        ELSE
          cur := cur || ch;
        END IF;
      END IF;
      pos := pos + 1;
    END LOOP;
    col_list := array_append(col_list, cur);
    v_cols := col_list;

    IF array_length(v_cols, 1) IS NULL OR array_length(v_cols, 1) < 6 THEN
      v_errors := array_append(v_errors, format('line %s: ожидается минимум 6 колонок, получено %s', v_i, COALESCE(array_length(v_cols, 1), 0)));
      CONTINUE;
    END IF;

    v_product_code := btrim(COALESCE(v_cols[1], ''));
    v_env_code := btrim(COALESCE(v_cols[2], ''));
    v_obj_type := lower(btrim(COALESCE(v_cols[3], '')));
    v_obj_name := btrim(COALESCE(v_cols[4], ''));
    v_metric_code := btrim(COALESCE(v_cols[5], ''));
    v_col6 := COALESCE(v_cols[6], '');

    IF v_product_code = '' OR v_env_code = '' OR v_obj_type = '' OR v_obj_name = '' OR v_metric_code = '' OR btrim(v_col6) = '' THEN
      v_errors := array_append(v_errors, format('line %s: есть пустые обязательные поля', v_i));
      CONTINUE;
    END IF;

    -- metric id
    SELECT id INTO v_metric_id FROM metric_catalog WHERE code = v_metric_code;
    IF v_metric_id IS NULL THEN
      v_errors := array_append(v_errors, format('line %s: метрика не найдена: %s', v_i, v_metric_code));
      CONTINUE;
    END IF;

    -- request_data json (новый формат) или query (старый формат)
    BEGIN
      IF left(btrim(v_col6), 1) = '{' THEN
        v_rd := (btrim(v_col6))::jsonb;
      ELSE
        v_rd := jsonb_build_object('query', btrim(v_col6));
      END IF;
    EXCEPTION WHEN others THEN
      v_errors := array_append(v_errors, format('line %s: request_data_json не JSON: %s', v_i, SQLERRM));
      CONTINUE;
    END;

    v_query := btrim(COALESCE(v_rd->>'query', ''));
    IF v_query = '' THEN
      v_errors := array_append(v_errors, format('line %s: в request_data нет обязательного поля query', v_i));
      CONTINUE;
    END IF;

    IF v_obj_type = 'vm' THEN
      SELECT v.id
      INTO v_vm_id
      FROM virtual_machine v
      JOIN product_environment pe ON pe.id = v.product_environment_id
      JOIN product p ON p.id = pe.product_id
      JOIN environment e ON e.id = pe.environment_id
      WHERE p.code = v_product_code
        AND e.code = v_env_code
        AND (v.host_name = v_obj_name OR v.ip = v_obj_name OR ('#' || v.id::text) = v_obj_name)
      ORDER BY v.id
      LIMIT 1;

      IF v_vm_id IS NULL THEN
        v_errors := array_append(v_errors, format('line %s: VM не найдена: %s/%s %s', v_i, v_product_code, v_env_code, v_obj_name));
        CONTINUE;
      END IF;

      SELECT count(*) INTO v_exists FROM virtual_machine_collect_config WHERE virtual_machine_id = v_vm_id AND metric_id = v_metric_id;
      INSERT INTO virtual_machine_collect_config (virtual_machine_id, metric_id, handler_type, request_data, enabled)
      VALUES (v_vm_id, v_metric_id, 'prometheus', v_rd, true)
      ON CONFLICT (virtual_machine_id, metric_id)
      DO UPDATE SET request_data = EXCLUDED.request_data, enabled = true;

      IF v_exists = 0 THEN v_created := v_created + 1; ELSE v_updated := v_updated + 1; END IF;

    ELSIF v_obj_type = 'okd' OR v_obj_type = 'okd_namespace' OR v_obj_type = 'okd namespace' THEN
      SELECT o.id
      INTO v_okd_id
      FROM okd o
      JOIN product_environment pe ON pe.id = o.product_environment_id
      JOIN product p ON p.id = pe.product_id
      JOIN environment e ON e.id = pe.environment_id
      WHERE p.code = v_product_code
        AND e.code = v_env_code
        AND (o.namespace = v_obj_name OR ('#' || o.id::text) = v_obj_name)
      ORDER BY o.id
      LIMIT 1;

      IF v_okd_id IS NULL THEN
        v_errors := array_append(v_errors, format('line %s: OKD не найден: %s/%s %s', v_i, v_product_code, v_env_code, v_obj_name));
        CONTINUE;
      END IF;

      SELECT count(*) INTO v_exists FROM okd_collect_config WHERE okd_id = v_okd_id AND metric_id = v_metric_id;
      INSERT INTO okd_collect_config (okd_id, metric_id, handler_type, request_data, enabled)
      VALUES (v_okd_id, v_metric_id, 'prometheus', v_rd, true)
      ON CONFLICT (okd_id, metric_id)
      DO UPDATE SET request_data = EXCLUDED.request_data, enabled = true;

      IF v_exists = 0 THEN v_created := v_created + 1; ELSE v_updated := v_updated + 1; END IF;

    ELSE
      SELECT c.id
      INTO v_container_id
      FROM container c
      JOIN product p ON p.id = c.product_id
      WHERE p.code = v_product_code
        AND (c.code = v_obj_name OR ('#' || c.id::text) = v_obj_name)
      ORDER BY c.id
      LIMIT 1;

      IF v_container_id IS NULL THEN
        v_errors := array_append(v_errors, format('line %s: контейнер не найден: %s %s', v_i, v_product_code, v_obj_name));
        CONTINUE;
      END IF;

      SELECT count(*) INTO v_exists FROM container_collect_config WHERE container_id = v_container_id AND metric_id = v_metric_id;
      INSERT INTO container_collect_config (container_id, metric_id, handler_type, request_data, enabled)
      VALUES (v_container_id, v_metric_id, 'prometheus', v_rd, true)
      ON CONFLICT (metric_id, container_id)
      DO UPDATE SET request_data = EXCLUDED.request_data, enabled = true;

      IF v_exists = 0 THEN v_created := v_created + 1; ELSE v_updated := v_updated + 1; END IF;
    END IF;

  END LOOP;

  RETURN jsonb_build_object(
    'created', v_created,
    'updated', v_updated,
    'errors', to_jsonb(v_errors)
  );
END;
$fn$;

-- Экспорт инфраструктуры (страница «Конфигурация») в CSV (для повторного импорта в /infra/import).
-- Формат: product_code;product_name;kontur;type;name;ip
-- type: OKD | VM
CREATE OR REPLACE FUNCTION infra_export_csv()
RETURNS text
LANGUAGE sql
STABLE
SET search_path TO public
AS $$
WITH rows AS (
  SELECT
    p.code AS product_code,
    p.name AS product_name,
    e.code AS kontur,
    'OKD'::text AS type,
    o.namespace AS name,
    ''::text AS ip
  FROM okd o
  JOIN product_environment pe ON pe.id = o.product_environment_id
  JOIN product p ON p.id = pe.product_id
  JOIN environment e ON e.id = pe.environment_id
  WHERE NULLIF(btrim(o.namespace), '') IS NOT NULL

  UNION ALL

  SELECT
    p.code AS product_code,
    p.name AS product_name,
    e.code AS kontur,
    'VM'::text AS type,
    v.host_name AS name,
    COALESCE(v.ip, '') AS ip
  FROM virtual_machine v
  JOIN product_environment pe ON pe.id = v.product_environment_id
  JOIN product p ON p.id = pe.product_id
  JOIN environment e ON e.id = pe.environment_id
  WHERE NULLIF(btrim(v.host_name), '') IS NOT NULL
)
SELECT
  -- BOM для Excel + заголовок
  E'\\uFEFF' ||
  'product_code;product_name;kontur;type;name;ip' || E'\\n' ||
  COALESCE(
    (
      SELECT string_agg(
        ia_csv_cell(product_code) || ';' ||
        ia_csv_cell(product_name) || ';' ||
        ia_csv_cell(kontur) || ';' ||
        ia_csv_cell(type) || ';' ||
        ia_csv_cell(name) || ';' ||
        ia_csv_cell(ip),
        E'\\n'
        ORDER BY product_code, kontur, type, name
      )
      FROM rows
    ),
    ''
  ) ||
  E'\\n'
$$;


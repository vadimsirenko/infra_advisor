-- Исправление переводов строк в infra_export_csv():
-- было E'\\n' (литералы "\n"), нужно E'\n' (реальный перевод строки).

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
  chr(65279) ||
  'product_code;product_name;kontur;type;name;ip' || E'\n' ||
  COALESCE(
    (
      SELECT string_agg(
        ia_csv_cell(product_code) || ';' ||
        ia_csv_cell(product_name) || ';' ||
        ia_csv_cell(kontur) || ';' ||
        ia_csv_cell(type) || ';' ||
        ia_csv_cell(name) || ';' ||
        ia_csv_cell(ip),
        E'\n'
        ORDER BY product_code, kontur, type, name
      )
      FROM rows
    ),
    ''
  ) ||
  E'\n'
$$;


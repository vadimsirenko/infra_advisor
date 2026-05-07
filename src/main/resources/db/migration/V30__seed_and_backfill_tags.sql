-- Сидинг базовых тэгов и backfill для существующих данных.
-- Цель: чтобы "из коробки" у каждого объекта инфры был хотя бы 1 тэг,
-- а также чтобы метрики/правила начали матчиться по тэгам без ручной настройки.

-- --- 1) Базовые тэги ----------------------------------------------------------

INSERT INTO tag (code, name, description)
VALUES
  ('container', 'Контейнер', 'Тэг по умолчанию для OKD_container (и в целом для контейнеров).'),
  ('okd', 'OKD', 'Тэг по умолчанию для OKD (namespace/cluster).'),
  ('linux', 'Linux', 'Тэг для ВМ/метрик/правил под Linux.'),
  ('windows', 'Windows', 'Тэг для ВМ/метрик/правил под Windows.')
ON CONFLICT ON CONSTRAINT uq_tag_code DO NOTHING;

-- --- 2) Backfill тэгов на объектах инфры -------------------------------------

-- VM: по умолчанию считаем Linux (Windows выставляется вручную/отдельной миграцией при наличии источника).
INSERT INTO virtual_machine_tag (virtual_machine_id, tag_id)
SELECT vm.id,
       (SELECT t.id FROM tag t WHERE t.code = 'linux')
FROM virtual_machine vm
ON CONFLICT DO NOTHING;

-- OKD: все OKD получают тэг okd.
INSERT INTO okd_tag (okd_id, tag_id)
SELECT o.id,
       (SELECT t.id FROM tag t WHERE t.code = 'okd')
FROM okd o
ON CONFLICT DO NOTHING;

-- container (сервис): все контейнеры получают тэг container.
INSERT INTO container_tag (container_id, tag_id)
SELECT c.id,
       (SELECT t.id FROM tag t WHERE t.code = 'container')
FROM container c
ON CONFLICT DO NOTHING;

-- --- 3) Backfill тэгов на metric_catalog -------------------------------------

-- Метрики OKD_container (и docker, если есть) считаем "container".
INSERT INTO metric_catalog_tag (metric_id, tag_id)
SELECT mc.id,
       (SELECT t.id FROM tag t WHERE t.code = 'container')
FROM metric_catalog mc
WHERE mc.infra_type IN ('okd_container', 'docker')
ON CONFLICT DO NOTHING;

-- Метрики OKD (namespace) получают тэг okd.
INSERT INTO metric_catalog_tag (metric_id, tag_id)
SELECT mc.id,
       (SELECT t.id FROM tag t WHERE t.code = 'okd')
FROM metric_catalog mc
WHERE mc.infra_type = 'okd'
ON CONFLICT DO NOTHING;

-- Метрики VM: по умолчанию linux.
INSERT INTO metric_catalog_tag (metric_id, tag_id)
SELECT mc.id,
       (SELECT t.id FROM tag t WHERE t.code = 'linux')
FROM metric_catalog mc
WHERE mc.infra_type = 'vm'
ON CONFLICT DO NOTHING;

-- --- 4) Backfill тэгов на recommendation_rule --------------------------------

-- Правила OKD_container (и docker, если появятся) считаем "container".
INSERT INTO recommendation_rule_tag (rule_id, tag_id)
SELECT rr.id,
       (SELECT t.id FROM tag t WHERE t.code = 'container')
FROM recommendation_rule rr
WHERE rr.infra_type IN ('okd_container', 'docker')
ON CONFLICT DO NOTHING;

-- Правила OKD (namespace) получают тэг okd.
INSERT INTO recommendation_rule_tag (rule_id, tag_id)
SELECT rr.id,
       (SELECT t.id FROM tag t WHERE t.code = 'okd')
FROM recommendation_rule rr
WHERE rr.infra_type = 'okd'
ON CONFLICT DO NOTHING;

-- Правила VM: по умолчанию linux.
INSERT INTO recommendation_rule_tag (rule_id, tag_id)
SELECT rr.id,
       (SELECT t.id FROM tag t WHERE t.code = 'linux')
FROM recommendation_rule rr
WHERE rr.infra_type = 'vm'
ON CONFLICT DO NOTHING;


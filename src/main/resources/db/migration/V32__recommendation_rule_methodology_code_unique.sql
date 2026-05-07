-- Уникальность правила по methodology_code.
-- Важно: до добавления UNIQUE нужно убрать дубли (они могли появиться из старых сидов/миграций).

-- 1) Нормализуем пустые строки в NULL (NULL в UNIQUE допускается сколько угодно раз).
UPDATE recommendation_rule
SET methodology_code = NULL
WHERE methodology_code IS NOT NULL AND btrim(methodology_code) = '';

-- 2) Если по одному и тому же methodology_code есть несколько строк — оставляем одну,
--    остальные обнуляем (иначе UNIQUE не создастся).
WITH ranked AS (
  SELECT
    id,
    methodology_code,
    row_number() OVER (
      PARTITION BY methodology_code
      ORDER BY
        enabled DESC,     -- сначала включённые
        priority ASC,     -- затем более приоритетные
        id ASC            -- затем «самая старая»
    ) AS rn
  FROM recommendation_rule
  WHERE methodology_code IS NOT NULL
)
UPDATE recommendation_rule r
SET methodology_code = NULL
FROM ranked x
WHERE r.id = x.id AND x.rn > 1;

-- 3) Уникальность по коду методологии.
ALTER TABLE recommendation_rule
  ADD CONSTRAINT uq_recommendation_rule_methodology_code UNIQUE (methodology_code);


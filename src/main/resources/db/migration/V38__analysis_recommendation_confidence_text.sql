-- Confidence в рекомендациях — это метка (high/medium/low), а не число.
-- Ранний вариант схемы ошибочно создал confidence как DOUBLE PRECISION.

ALTER TABLE analysis_recommendation
  ALTER COLUMN confidence TYPE VARCHAR(32);


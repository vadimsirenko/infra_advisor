-- Результат анализа для UI/отчётов хранится в resource_analysis_snapshot (+ resource_analysis_snapshot_rule).
-- Таблицы по analysis_run больше не используются приложением.

DROP TABLE IF EXISTS analysis_recommendation CASCADE;
DROP TABLE IF EXISTS analysis_sizing_delta CASCADE;

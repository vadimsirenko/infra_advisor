-- Доп. поля снапшота: чтобы дашборд/таблица управления ресурсами
-- могли сортировать и фильтровать так же, как карточка ресурса.

ALTER TABLE analysis_run
  ADD COLUMN load_score DOUBLE PRECISION,
  ADD COLUMN has_issues BOOLEAN;

CREATE INDEX idx_analysis_run_has_issues ON analysis_run (has_issues);

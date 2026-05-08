-- Единый журнал задач: сбор метрик и анализ.
-- task_type: metrics | analysis

ALTER TABLE collector_run_log
  ADD COLUMN task_type VARCHAR(16) NOT NULL DEFAULT 'metrics';

CREATE INDEX idx_collector_run_log_task_type ON collector_run_log (task_type);

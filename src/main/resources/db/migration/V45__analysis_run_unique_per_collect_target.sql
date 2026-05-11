-- Ровно одна строка analysis_run на непустой collect_target_id (очередь пересчёта по цели сбора).

DELETE FROM analysis_run r
WHERE r.collect_target_id IS NOT NULL
  AND r.id IN (
      SELECT x.id
      FROM (
          SELECT r2.id,
                 ROW_NUMBER() OVER (
                     PARTITION BY r2.collect_target_id
                     ORDER BY CASE WHEN r2.status = 'success' THEN 0 ELSE 1 END,
                              COALESCE(r2.completed_at, r2.created_at) DESC NULLS LAST,
                              r2.id DESC
                 ) AS rn
          FROM analysis_run r2
          WHERE r2.collect_target_id IS NOT NULL
      ) x
      WHERE x.rn > 1
  );

CREATE UNIQUE INDEX IF NOT EXISTS uq_analysis_run_collect_target_id
  ON analysis_run (collect_target_id)
  WHERE collect_target_id IS NOT NULL;

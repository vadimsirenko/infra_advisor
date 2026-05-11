-- На каждый collect_target_id оставляем рекомендации только у одного «актуального» analysis_run
-- (как для analysis_sizing_delta в V41). У остальных прогонов строк в analysis_recommendation не будет.
-- Если последний прогон не вставлял рекомендаций — для этой цели в таблице пусто.

DELETE FROM analysis_recommendation ar
USING analysis_run ro
WHERE ar.run_id = ro.id
  AND ro.collect_target_id IS NOT NULL
  AND ro.id <> (
      SELECT ri.id
      FROM analysis_run ri
      WHERE ri.collect_target_id = ro.collect_target_id
      ORDER BY COALESCE(ri.completed_at, ri.created_at) DESC NULLS LAST, ri.id DESC
      LIMIT 1
  );

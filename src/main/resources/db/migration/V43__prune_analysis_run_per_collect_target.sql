-- На каждый collect_target_id оставляем один analysis_run (как один resource_analysis_snapshot).
-- Сначала успешные прогоны (status = success), среди них — самый свежий по времени завершения;
-- если успешных нет — оставляем один последний по времени среди остальных.
-- Дочерние analysis_recommendation / analysis_sizing_delta удаляются каскадом.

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

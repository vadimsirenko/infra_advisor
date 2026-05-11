-- Оставляем по одному ряду sizing на collect_target_id: самый свежий прогон analysis_run.
-- Исторические дубликаты накапливались при каждом успешном run; UI читает resource_analysis_snapshot.

DELETE FROM analysis_sizing_delta d
WHERE d.id IN (
    SELECT x.id
    FROM (
        SELECT d2.id,
               ROW_NUMBER() OVER (
                   PARTITION BY d2.collect_target_id
                   ORDER BY COALESCE(r.completed_at, r.created_at) DESC NULLS LAST,
                            r.id DESC,
                            d2.id DESC
               ) AS rn
        FROM analysis_sizing_delta d2
        INNER JOIN analysis_run r ON r.id = d2.run_id
        WHERE d2.collect_target_id IS NOT NULL
    ) x
    WHERE x.rn > 1
);

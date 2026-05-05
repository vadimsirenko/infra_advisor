package com.infraadvisor.config;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Небольшой runtime-патч схемы для очень старых локальных БД (до актуальных миграций Flyway).
 * <p>
 * Основной путь — Flyway; здесь только мягкое добавление колонок/таблиц, если схема отстаёт,
 * чтобы JPA не падал на SELECT.
 */
@Component
@RequiredArgsConstructor
public class DbSchemaPatch {

    private final JdbcTemplate jdbc;

    @PostConstruct
    public void patch() {
        try {
            // ---- okd_pod: replicas count (discovery via FIND_CONTAINERS) ----
            jdbc.execute(
                    """
                    ALTER TABLE okd_pod
                      ADD COLUMN IF NOT EXISTS replic_count INTEGER NOT NULL DEFAULT 0
                    """);

            // ---- collect_target indexes (okd_container now uses okd_id + container_id) ----
            // Older DBs had uq_collect_target_okd as "unique(okd_id) where okd_id is not null" which conflicts
            // with okd_container rows (they now also have okd_id).
            jdbc.execute("DROP INDEX IF EXISTS uq_collect_target_okd");
            jdbc.execute(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS uq_collect_target_okd
                      ON collect_target (okd_id)
                      WHERE infra_type = 'okd' AND okd_id IS NOT NULL
                    """);

            // ---- collect_target constraints & indexes for okd_container scope ----
            // Legacy schema:
            // - had CHECK collect_target_one_ref that forbids having both container_id and okd_id
            // - had uq_collect_target_container_infra (container_id, infra_type)
            // New schema:
            // - okd_container is scoped by (okd_id, container_id)
            jdbc.execute("ALTER TABLE collect_target DROP CONSTRAINT IF EXISTS collect_target_one_ref");
            jdbc.execute("ALTER TABLE collect_target DROP CONSTRAINT IF EXISTS collect_target_infra_matches_ref");
            jdbc.execute(
                    """
                    ALTER TABLE collect_target
                      ADD CONSTRAINT collect_target_infra_matches_ref CHECK (
                        (infra_type = 'okd_container' AND container_id IS NOT NULL AND okd_id IS NOT NULL
                          AND virtual_machine_id IS NULL)
                        OR (infra_type = 'docker' AND container_id IS NOT NULL
                          AND virtual_machine_id IS NULL AND okd_id IS NULL)
                        OR (infra_type = 'vm' AND virtual_machine_id IS NOT NULL
                          AND container_id IS NULL AND okd_id IS NULL)
                        OR (infra_type = 'okd' AND okd_id IS NOT NULL
                          AND container_id IS NULL AND virtual_machine_id IS NULL)
                      )
                    """);

            jdbc.execute("DROP INDEX IF EXISTS uq_collect_target_container_infra");
            jdbc.execute(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS uq_collect_target_okd_container
                      ON collect_target (okd_id, container_id)
                      WHERE infra_type = 'okd_container' AND okd_id IS NOT NULL AND container_id IS NOT NULL
                    """);
            jdbc.execute(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS uq_collect_target_docker_container
                      ON collect_target (container_id)
                      WHERE infra_type = 'docker' AND container_id IS NOT NULL
                    """);
            jdbc.execute(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS uq_collect_target_vm
                      ON collect_target (virtual_machine_id)
                      WHERE virtual_machine_id IS NOT NULL
                    """);

            jdbc.execute(
                    """
                    ALTER TABLE collector_run_log
                      ADD COLUMN IF NOT EXISTS infra_type VARCHAR(32),
                      ADD COLUMN IF NOT EXISTS okd_id INTEGER,
                      ADD COLUMN IF NOT EXISTS virtual_machine_id INTEGER,
                      ADD COLUMN IF NOT EXISTS metric_id INTEGER
                    """);

            // ---- metrics daily key (metric_date, collect_target_id, metric_id) ----
            jdbc.execute("ALTER TABLE metrics ADD COLUMN IF NOT EXISTS metric_date DATE");
            // backfill (best-effort)
            jdbc.execute("UPDATE metrics SET metric_date = ts::date WHERE metric_date IS NULL");
            // remove duplicates if any (keep latest ts)
            jdbc.execute(
                    """
                    DELETE FROM metrics m
                    USING (
                      SELECT metric_date, collect_target_id, metric_id, ts,
                             row_number() OVER (PARTITION BY metric_date, collect_target_id, metric_id ORDER BY ts DESC) AS rn
                      FROM metrics
                      WHERE metric_date IS NOT NULL
                    ) d
                    WHERE m.metric_date = d.metric_date
                      AND m.collect_target_id = d.collect_target_id
                      AND m.metric_id = d.metric_id
                      AND m.ts = d.ts
                      AND d.rn > 1
                    """);
            jdbc.execute(
                    "CREATE UNIQUE INDEX IF NOT EXISTS uq_metrics_day_target_metric ON metrics(metric_date, collect_target_id, metric_id)");
            jdbc.execute(
                    "CREATE INDEX IF NOT EXISTS idx_metrics_target_metric_date ON metrics(collect_target_id, metric_id, metric_date)");
            jdbc.execute(
                    "CREATE INDEX IF NOT EXISTS idx_metrics_target_date_desc ON metrics(collect_target_id, metric_date DESC)");

            jdbc.execute(
                    """
                    CREATE TABLE IF NOT EXISTS collector_run_errors (
                      id BIGSERIAL PRIMARY KEY,
                      run_id INTEGER NOT NULL REFERENCES collector_run_log (id) ON DELETE CASCADE,
                      metric_id INTEGER,
                      collect_target_id INTEGER,
                      config TEXT NOT NULL DEFAULT '',
                      request TEXT NOT NULL DEFAULT '',
                      response TEXT NOT NULL DEFAULT '',
                      message TEXT NOT NULL DEFAULT '',
                      created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
                    )
                    """);
            jdbc.execute("CREATE INDEX IF NOT EXISTS idx_collector_run_errors_run_id ON collector_run_errors (run_id)");
        } catch (Exception ignored) {
            // БД не готова или таблицы ещё нет — игнорируем; нормальная схема придёт из Flyway.
        }
    }
}


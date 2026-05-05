package com.infraadvisor.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Настройки фонового обработчика очереди сборщика (CollectorRunWorker).
 *
 * <p>Значения можно переопределять через переменные окружения или application.yml.
 */
@ConfigurationProperties(prefix = "collector.run-worker")
public record CollectorRunWorkerProperties(
        /** Размер пула потоков для параллельных загрузок метрик. */
        int threads,
        /** Максимальная очередь задач (чтобы не раздувать память при большом числе метрик). */
        int queueCapacity,
        /**
         * Через сколько минут после {@code claimed_at} считать {@code running} зависшим и помечать {@code failed}.
         * {@code 0} — не выполнять reclaim (только ручная чистка в БД).
         */
        Integer staleRunningReclaimMinutes,
        /**
         * Семафор: сколько одновременных вызовов Prometheus из воркера. {@code 0} или {@code null} — {@code min(threads, 8)}.
         */
        Integer maxConcurrentMetricLoads) {

    public CollectorRunWorkerProperties {
        if (threads <= 0) {
            threads = 4;
        }
        if (queueCapacity <= 0) {
            queueCapacity = 1000;
        }
    }

    /** Дефолт 90 минут, если свойство не задано. */
    public int staleRunningReclaimMinutesOrDefault() {
        return staleRunningReclaimMinutes == null ? 90 : staleRunningReclaimMinutes;
    }

    /** Лимит параллельных HTTP к Prometheus на один «тик» воркера. */
    public int maxConcurrentPrometheusCalls() {
        int pool = Math.max(1, threads);
        if (maxConcurrentMetricLoads != null && maxConcurrentMetricLoads > 0) {
            return Math.min(maxConcurrentMetricLoads, pool * 16);
        }
        return Math.min(pool, 8);
    }
}


package com.infraadvisor.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class CollectorRunWorkerConfig {

    @Bean
    @ConditionalOnProperty(
            name = "collector.run-worker.enabled",
            havingValue = "true",
            matchIfMissing = true)
    public AsyncTaskExecutor collectorRunWorkerExecutor(CollectorRunWorkerProperties props) {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setThreadNamePrefix("collector-run-");
        ex.setCorePoolSize(props.threads());
        ex.setMaxPoolSize(props.threads());
        ex.setQueueCapacity(props.queueCapacity());
        ex.setAwaitTerminationSeconds(30);
        ex.setWaitForTasksToCompleteOnShutdown(true);
        ex.initialize();
        return ex;
    }
}


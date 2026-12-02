package com.smartlineops.monitoring;

import java.util.concurrent.Executor;

import com.smartlineops.config.SmartLineOpsProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
@EnableAsync
@EnableScheduling
public class BackendRuntimeConfiguration {

    @Bean("monitoringEventExecutor")
    Executor monitoringEventExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(64);
        executor.setThreadNamePrefix("monitoring-event-");
        executor.initialize();
        return executor;
    }

    @Bean("ingestionExecutor")
    Executor ingestionExecutor(SmartLineOpsProperties properties) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        int workers = Math.max(1, properties.getIngestion().getMaxConcurrentJobs());
        executor.setCorePoolSize(workers);
        executor.setMaxPoolSize(workers);
        // 有界佇列容納啟動索引批次，滿載時由 executor 明確拒絕，不持續堆積記憶體。
        executor.setQueueCapacity(40);
        executor.setThreadNamePrefix("knowledge-ingestion-");
        executor.initialize();
        return executor;
    }
}

package com.talentpipe.ai;

import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Isolated bounded executor for asynchronous embedding generation so slow AI calls
 * never delay CV uploads, job publishing, verification emails, or screening.
 */
@Configuration
public class EmbeddingAsyncConfig {

    public static final String EMBEDDING_EXECUTOR = "embeddingExecutor";
    private static final Logger log = LoggerFactory.getLogger(EmbeddingAsyncConfig.class);

    @Bean(name = EMBEDDING_EXECUTOR)
    public Executor embeddingExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("embedding-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(15);
        executor.setRejectedExecutionHandler((task, pool) ->
                log.warn("Embedding queue is full — target will be backfilled later"));
        executor.initialize();
        return executor;
    }
}

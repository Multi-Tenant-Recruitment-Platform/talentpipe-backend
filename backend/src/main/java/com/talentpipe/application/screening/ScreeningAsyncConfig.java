package com.talentpipe.application.screening;

import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Isolated bounded executor for asynchronous AI CV screening so slow LLM
 * calls never block HTTP request threads, verification emails, or CV extraction.
 */
@Configuration
public class ScreeningAsyncConfig {

    private static final Logger log = LoggerFactory.getLogger(ScreeningAsyncConfig.class);

    /** Executor bean name referenced by {@code @Async} screening listeners. */
    public static final String AI_SCREENING_EXECUTOR = "aiScreeningExecutor";

    @Bean(name = AI_SCREENING_EXECUTOR)
    public Executor aiScreeningExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("ai-screen-");
        // Drop into log rather than blocking web request threads via CallerRunsPolicy.
        executor.setRejectedExecutionHandler((task, pool) ->
                log.warn("AI screening queue is full — application remains PENDING for manual rescore"));
        executor.initialize();
        return executor;
    }
}

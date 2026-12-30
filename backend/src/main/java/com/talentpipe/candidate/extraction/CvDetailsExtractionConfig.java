package com.talentpipe.candidate.extraction;

import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Isolated bounded executor for LLM-backed CV detail parsing so slow calls never
 * starve fast plain-text extraction or email delivery.
 */
@Configuration
public class CvDetailsExtractionConfig {

    private static final Logger log = LoggerFactory.getLogger(CvDetailsExtractionConfig.class);
    public static final String CV_DETAILS_EXECUTOR = "cvDetailsExecutor";
    private static final int AWAIT_TERMINATION_SECONDS = 15;

    @Bean(name = CV_DETAILS_EXECUTOR)
    public Executor cvDetailsExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(3);
        executor.setQueueCapacity(50);
        executor.setThreadNamePrefix("cv-details-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(AWAIT_TERMINATION_SECONDS);
        executor.setRejectedExecutionHandler((task, pool) ->
                log.warn("CV details extraction queue is full - details remain PENDING"));
        executor.initialize();
        return executor;
    }
}

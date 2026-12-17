package com.talentpipe.application.screening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@ExtendWith(OutputCaptureExtension.class)
class ScreeningAsyncConfigTest {

    @Test
    void createsBoundedAiScreeningExecutor_andDropsOverflowSafely(CapturedOutput output) throws InterruptedException {
        ScreeningAsyncConfig config = new ScreeningAsyncConfig();
        ThreadPoolTaskExecutor executor = (ThreadPoolTaskExecutor) config.aiScreeningExecutor();
        try {
            assertThat(executor.getThreadNamePrefix()).isEqualTo("ai-screen-");
            CountDownLatch started = new CountDownLatch(1);
            AtomicReference<String> threadName = new AtomicReference<>();

            executor.execute(() -> {
                threadName.set(Thread.currentThread().getName());
                started.countDown();
            });

            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(threadName.get()).startsWith("ai-screen-");
            assertThatCode(() -> executor.getThreadPoolExecutor()
                    .getRejectedExecutionHandler()
                    .rejectedExecution(() -> {}, executor.getThreadPoolExecutor()))
                    .doesNotThrowAnyException();
            assertThat(output).contains("AI screening queue is full");
        } finally {
            executor.shutdown();
        }
    }
}

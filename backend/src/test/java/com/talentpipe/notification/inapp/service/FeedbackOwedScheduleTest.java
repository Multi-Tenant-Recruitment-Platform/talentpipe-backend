package com.talentpipe.notification.inapp.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** The integration tests switch the timer off, so this is what proves it runs in production. */
class FeedbackOwedScheduleTest {

    private final FeedbackOwedNotifier notifier = mock(FeedbackOwedNotifier.class);

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withBean(FeedbackOwedNotifier.class, () -> notifier)
            .withUserConfiguration(FeedbackOwedSchedule.class);

    @Test
    void itRunsByItself() {
        context.withPropertyValues("talentpipe.notifications.feedback-owed.interval=20ms")
                .run(started -> verify(notifier, timeout(5_000).atLeast(2)).notifyOwed());
    }

    @Test
    void itStartsWithTheSettingsOfApplicationYml() {
        context.withInitializer(new ConfigDataApplicationContextInitializer())
                .run(started -> assertThat(started).hasNotFailed().hasSingleBean(FeedbackOwedSchedule.class));
    }

    @Test
    void itCanBeSwitchedOff() {
        context.withPropertyValues("talentpipe.notifications.feedback-owed.enabled=false")
                .run(started -> assertThat(started).doesNotHaveBean(FeedbackOwedSchedule.class));
    }
}

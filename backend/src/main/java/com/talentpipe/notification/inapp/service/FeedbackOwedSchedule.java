package com.talentpipe.notification.inapp.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Looks for owed feedback every so often, unless switched off. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "talentpipe.notifications.feedback-owed.enabled", havingValue = "true",
        matchIfMissing = true)
class FeedbackOwedSchedule {

    private final FeedbackOwedNotifier notifier;

    FeedbackOwedSchedule(FeedbackOwedNotifier notifier) {
        this.notifier = notifier;
    }

    /** A run that fails is logged by the scheduler, and the next one asks about the same interviews. */
    @Scheduled(initialDelayString = "${talentpipe.notifications.feedback-owed.interval:1m}",
            fixedDelayString = "${talentpipe.notifications.feedback-owed.interval:1m}")
    void run() {
        notifier.notifyOwed();
    }
}

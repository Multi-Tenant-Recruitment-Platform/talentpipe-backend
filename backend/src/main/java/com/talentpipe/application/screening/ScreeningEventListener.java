package com.talentpipe.application.screening;

import com.talentpipe.application.event.ApplicationRescoreRequestedEvent;
import com.talentpipe.application.event.ApplicationSubmittedEvent;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Dispatches post-commit async AI screening jobs onto {@link ScreeningAsyncConfig#AI_SCREENING_EXECUTOR}.
 */
@Component
public class ScreeningEventListener {

    private static final Logger log = LoggerFactory.getLogger(ScreeningEventListener.class);

    private final ApplicationScreeningOrchestrator orchestrator;

    public ScreeningEventListener(ApplicationScreeningOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    @Async(ScreeningAsyncConfig.AI_SCREENING_EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onSubmitted(ApplicationSubmittedEvent event) {
        dispatch(event.applicationId(), false);
    }

    @Async(ScreeningAsyncConfig.AI_SCREENING_EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRescoreRequested(ApplicationRescoreRequestedEvent event) {
        dispatch(event.applicationId(), true);
    }

    private void dispatch(UUID applicationId, boolean bypassCache) {
        try {
            orchestrator.screen(applicationId, bypassCache);
        } catch (Exception ex) {
            String correlationId = UUID.randomUUID().toString();
            log.error("Async screening dispatch failed [correlationId={}, applicationId={}, bypassCache={}]",
                    correlationId, applicationId, bypassCache, ex);
        }
    }
}

package com.talentpipe.matching.scoring;

import com.talentpipe.ai.CvEmbeddingUpdatedEvent;
import com.talentpipe.ai.JobEmbeddingUpdatedEvent;
import com.talentpipe.application.event.ApplicationSubmittedEvent;
import com.talentpipe.job.event.VacancyPublishedOrUpdatedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Keeps {@code application_match_scores} synchronized whenever embeddings, job skills, or
 * applications change. Errors are logged and contained so uploads, publishes, and applications
 * never fail because of a score refresh issue.
 */
@Component
public class ApplicationMatchScoreListener {

    private static final Logger log = LoggerFactory.getLogger(ApplicationMatchScoreListener.class);

    private final ApplicationMatchScoreRepository repository;

    public ApplicationMatchScoreListener(ApplicationMatchScoreRepository repository) {
        this.repository = repository;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onCvEmbeddingUpdated(CvEmbeddingUpdatedEvent event) {
        runSafely("cv=" + event.cvId(), () -> repository.recomputeForCv(event.cvId()));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onJobEmbeddingUpdated(JobEmbeddingUpdatedEvent event) {
        runSafely("job=" + event.jobId(), () -> repository.recomputeForJob(event.tenantId(), event.jobId()));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onVacancyPublishedOrUpdated(VacancyPublishedOrUpdatedEvent event) {
        runSafely("vacancy=" + event.vacancyId(),
                () -> repository.recomputeForJob(event.tenantId(), event.vacancyId()));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onApplicationSubmitted(ApplicationSubmittedEvent event) {
        runSafely("application=" + event.applicationId(),
                () -> repository.recomputeForApplication(event.tenantId(), event.applicationId()));
    }

    private void runSafely(String target, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException ex) {
            log.warn("Skipped hybrid match score refresh for {} ({})", target, ex.getClass().getSimpleName());
        }
    }
}

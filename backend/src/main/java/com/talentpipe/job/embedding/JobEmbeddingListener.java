package com.talentpipe.job.embedding;

import com.talentpipe.ai.EmbeddingAsyncConfig;
import com.talentpipe.ai.EmbeddingSyncCoordinator;
import com.talentpipe.job.embedding.JobEmbeddingRepository.VacancyKey;
import com.talentpipe.job.event.VacancyPublishedOrUpdatedEvent;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Generates or refreshes a published vacancy embedding asynchronously after commit.
 */
@Component
public class JobEmbeddingListener {

    private final EmbeddingSyncCoordinator coordinator;
    private final JobEmbeddingTarget target;

    public JobEmbeddingListener(EmbeddingSyncCoordinator coordinator, JobEmbeddingTarget target) {
        this.coordinator = coordinator;
        this.target = target;
    }

    @Async(EmbeddingAsyncConfig.EMBEDDING_EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onVacancyPublishedOrUpdated(VacancyPublishedOrUpdatedEvent event) {
        coordinator.sync(target, new VacancyKey(event.vacancyId(), event.tenantId()));
    }
}

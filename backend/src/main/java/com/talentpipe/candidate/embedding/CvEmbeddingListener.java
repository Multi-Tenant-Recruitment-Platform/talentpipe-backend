package com.talentpipe.candidate.embedding;

import com.talentpipe.ai.EmbeddingAsyncConfig;
import com.talentpipe.ai.EmbeddingSyncCoordinator;
import com.talentpipe.candidate.event.CvTextExtractedEvent;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Generates or reuses a CV embedding asynchronously after extracted text commits.
 */
@Component
public class CvEmbeddingListener {

    private final EmbeddingSyncCoordinator coordinator;
    private final CvEmbeddingTarget target;

    public CvEmbeddingListener(EmbeddingSyncCoordinator coordinator, CvEmbeddingTarget target) {
        this.coordinator = coordinator;
        this.target = target;
    }

    @Async(EmbeddingAsyncConfig.EMBEDDING_EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onCvTextExtracted(CvTextExtractedEvent event) {
        coordinator.sync(target, event.cvId());
    }
}

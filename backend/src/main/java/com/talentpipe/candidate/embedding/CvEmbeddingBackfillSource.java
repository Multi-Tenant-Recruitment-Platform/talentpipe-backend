package com.talentpipe.candidate.embedding;

import com.talentpipe.ai.EmbeddingBackfillSource;
import com.talentpipe.ai.EmbeddingSyncCoordinator;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Candidate-module backfill adapter syncing {@code EXTRACTED} CVs missing a current embedding.
 */
@Component
public class CvEmbeddingBackfillSource implements EmbeddingBackfillSource {

    private final CvEmbeddingRepository embeddingRepository;
    private final CvEmbeddingTarget target;
    private final EmbeddingSyncCoordinator coordinator;

    public CvEmbeddingBackfillSource(CvEmbeddingRepository embeddingRepository,
                                     CvEmbeddingTarget target,
                                     EmbeddingSyncCoordinator coordinator) {
        this.embeddingRepository = embeddingRepository;
        this.target = target;
        this.coordinator = coordinator;
    }

    @Override
    public String sourceName() {
        return "CV";
    }

    @Override
    public int backfillMissing(String modelVersion, int limit) {
        List<UUID> missingIds = embeddingRepository.findCvIdsMissingEmbedding(modelVersion, limit);
        int synced = 0;
        for (UUID cvId : missingIds) {
            if (coordinator.sync(target, cvId)) {
                synced++;
            }
        }
        return synced;
    }
}

package com.talentpipe.job.embedding;

import com.talentpipe.ai.EmbeddingBackfillSource;
import com.talentpipe.ai.EmbeddingSyncCoordinator;
import com.talentpipe.job.embedding.JobEmbeddingRepository.VacancyKey;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Job-module backfill adapter syncing {@code PUBLISHED} vacancies missing a current embedding.
 */
@Component
public class JobEmbeddingBackfillSource implements EmbeddingBackfillSource {

    private final JobEmbeddingRepository embeddingRepository;
    private final JobEmbeddingTarget target;
    private final EmbeddingSyncCoordinator coordinator;

    public JobEmbeddingBackfillSource(JobEmbeddingRepository embeddingRepository,
                                      JobEmbeddingTarget target,
                                      EmbeddingSyncCoordinator coordinator) {
        this.embeddingRepository = embeddingRepository;
        this.target = target;
        this.coordinator = coordinator;
    }

    @Override
    public String sourceName() {
        return "PUBLISHED_JOB";
    }

    @Override
    public int backfillMissing(String modelVersion, int limit) {
        List<VacancyKey> missingKeys = embeddingRepository.findPublishedJobsMissingEmbedding(modelVersion, limit);
        int synced = 0;
        for (VacancyKey key : missingKeys) {
            if (coordinator.sync(target, key)) {
                synced++;
            }
        }
        return synced;
    }
}

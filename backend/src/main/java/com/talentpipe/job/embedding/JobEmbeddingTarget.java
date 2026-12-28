package com.talentpipe.job.embedding;

import com.talentpipe.ai.ContentHash;
import com.talentpipe.ai.EmbeddingKind;
import com.talentpipe.ai.EmbeddingResult;
import com.talentpipe.ai.EmbeddingSyncTarget;
import com.talentpipe.ai.JobEmbeddingUpdatedEvent;
import com.talentpipe.ai.Sha256ContentHasher;
import com.talentpipe.job.embedding.JobEmbeddingRepository.VacancyKey;
import com.talentpipe.job.entity.VacancyStatus;
import com.talentpipe.job.repository.JobVacancyRepository;
import java.util.Optional;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Embedding sync strategy for {@code PUBLISHED} vacancies. Cross-tenant hash reuse is
 * intentionally disabled so job embeddings never leak or share rows across tenants.
 */
@Component
public class JobEmbeddingTarget implements EmbeddingSyncTarget<VacancyKey> {

    private final JobVacancyRepository vacancyRepository;
    private final JobEmbeddingRepository embeddingRepository;
    private final ApplicationEventPublisher events;

    public JobEmbeddingTarget(JobVacancyRepository vacancyRepository,
                              JobEmbeddingRepository embeddingRepository,
                              ApplicationEventPublisher events) {
        this.vacancyRepository = vacancyRepository;
        this.embeddingRepository = embeddingRepository;
        this.events = events;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<PreparedInput> loadIfEligible(VacancyKey key) {
        return vacancyRepository.findByIdAndTenantId(key.vacancyId(), key.tenantId())
                .filter(vacancy -> vacancy.getStatus() == VacancyStatus.PUBLISHED)
                .map(vacancy -> JobEmbeddingFormatter.format(vacancy.getIndustry(), vacancy.content()))
                .filter(text -> !text.isEmpty())
                .map(text -> new PreparedInput(EmbeddingKind.JOB, text, Sha256ContentHasher.hash(text)));
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean isCurrent(VacancyKey key, ContentHash contentHash, String modelVersion) {
        return embeddingRepository.hasMatchingEmbedding(key, contentHash, modelVersion);
    }

    @Override
    public boolean tryReuseByHash(VacancyKey key, ContentHash contentHash, String modelVersion) {
        return false;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void save(VacancyKey key, ContentHash contentHash, EmbeddingResult result) {
        embeddingRepository.upsert(key, contentHash, result);
        events.publishEvent(new JobEmbeddingUpdatedEvent(key.tenantId(), key.vacancyId()));
    }
}

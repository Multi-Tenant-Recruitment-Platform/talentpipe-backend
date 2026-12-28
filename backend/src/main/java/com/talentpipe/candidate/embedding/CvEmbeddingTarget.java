package com.talentpipe.candidate.embedding;

import com.talentpipe.ai.ContentHash;
import com.talentpipe.ai.CvEmbeddingUpdatedEvent;
import com.talentpipe.ai.EmbeddingKind;
import com.talentpipe.ai.EmbeddingResult;
import com.talentpipe.ai.EmbeddingSyncTarget;
import com.talentpipe.ai.Sha256ContentHasher;
import com.talentpipe.candidate.entity.CandidateCv;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.repository.CandidateCvRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Embedding sync strategy for candidate CVs (both active and archived {@code EXTRACTED} rows).
 * Each method runs in a short {@code REQUIRES_NEW} transaction so no connection is held across AI I/O.
 */
@Component
public class CvEmbeddingTarget implements EmbeddingSyncTarget<UUID> {

    private final CandidateCvRepository cvRepository;
    private final CvEmbeddingRepository embeddingRepository;
    private final ApplicationEventPublisher events;

    public CvEmbeddingTarget(CandidateCvRepository cvRepository,
                             CvEmbeddingRepository embeddingRepository,
                             ApplicationEventPublisher events) {
        this.cvRepository = cvRepository;
        this.embeddingRepository = embeddingRepository;
        this.events = events;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<PreparedInput> loadIfEligible(UUID cvId) {
        return cvRepository.findById(cvId)
                .filter(cv -> cv.getExtractionStatus() == CvExtractionStatus.EXTRACTED)
                .map(CandidateCv::getExtractedText)
                .map(CvEmbeddingTextFormatter::format)
                .filter(text -> !text.isEmpty())
                .map(text -> new PreparedInput(EmbeddingKind.CV, text, Sha256ContentHasher.hash(text)));
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean isCurrent(UUID cvId, ContentHash contentHash, String modelVersion) {
        return embeddingRepository.hasMatchingEmbedding(cvId, contentHash, modelVersion);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean tryReuseByHash(UUID cvId, ContentHash contentHash, String modelVersion) {
        boolean reused = embeddingRepository.copyByContentHash(cvId, contentHash, modelVersion);
        if (reused) {
            events.publishEvent(new CvEmbeddingUpdatedEvent(cvId));
        }
        return reused;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void save(UUID cvId, ContentHash contentHash, EmbeddingResult result) {
        embeddingRepository.upsert(cvId, contentHash, result);
        events.publishEvent(new CvEmbeddingUpdatedEvent(cvId));
    }
}

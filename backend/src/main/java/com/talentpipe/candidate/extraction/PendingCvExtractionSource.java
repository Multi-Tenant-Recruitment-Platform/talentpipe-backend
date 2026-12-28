package com.talentpipe.candidate.extraction;

import com.talentpipe.ai.EmbeddingBackfillSource;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.repository.CandidateCvRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.core.annotation.Order;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;

/**
 * Backfill step that reads the CVs still {@code PENDING}: those uploaded while
 * the AI service was down, which would otherwise never get a match score.
 *
 * <p>Runs before the other sources, because only an {@code EXTRACTED} CV can be
 * embedded. A CV that fails again stays {@code PENDING} for the next backfill.</p>
 */
@Component
@Order(PendingCvExtractionSource.BEFORE_EMBEDDINGS)
public class PendingCvExtractionSource implements EmbeddingBackfillSource {

    static final int BEFORE_EMBEDDINGS = 0;

    private final CandidateCvRepository cvRepository;
    private final CvExtractionDispatcher dispatcher;

    public PendingCvExtractionSource(CandidateCvRepository cvRepository, CvExtractionDispatcher dispatcher) {
        this.cvRepository = cvRepository;
        this.dispatcher = dispatcher;
    }

    @Override
    public String sourceName() {
        return "PENDING_CV_TEXT";
    }

    @Override
    public int backfillMissing(String modelVersion, int limit) {
        List<UUID> pending = cvRepository.findIdsByExtractionStatus(CvExtractionStatus.PENDING, Limit.of(limit));
        int settled = 0;
        for (UUID cvId : pending) {
            if (dispatcher.extractNow(cvId)) {
                settled++;
            }
        }
        return settled;
    }
}

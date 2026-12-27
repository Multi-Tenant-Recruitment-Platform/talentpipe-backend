package com.talentpipe.ai;

import java.util.Optional;

/**
 * Strategy contract encapsulating entity-specific eligibility, freshness checks,
 * optional hash reuse, and short-transaction persistence for {@link EmbeddingSyncCoordinator}.
 */
public interface EmbeddingSyncTarget<I> {

    record PreparedInput(EmbeddingKind kind, String canonicalText, ContentHash contentHash) {
    }

    Optional<PreparedInput> loadIfEligible(I targetId);

    boolean isCurrent(I targetId, ContentHash contentHash, String modelVersion);

    boolean tryReuseByHash(I targetId, ContentHash contentHash, String modelVersion);

    void save(I targetId, ContentHash contentHash, EmbeddingResult result);
}

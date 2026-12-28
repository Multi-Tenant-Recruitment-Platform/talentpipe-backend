package com.talentpipe.ai;

import java.util.UUID;

/**
 * Domain event emitted after a CV embedding row is stored or reused in {@code cv_embeddings}.
 */
public record CvEmbeddingUpdatedEvent(UUID cvId) {
}

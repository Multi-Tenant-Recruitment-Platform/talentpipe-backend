package com.talentpipe.ai;

import java.util.UUID;

/**
 * Domain event emitted after a job embedding row is stored in {@code job_embeddings}.
 */
public record JobEmbeddingUpdatedEvent(UUID tenantId, UUID jobId) {
}

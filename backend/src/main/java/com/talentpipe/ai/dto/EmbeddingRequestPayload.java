package com.talentpipe.ai.dto;

/**
 * Request body sent to {@code POST /api/v1/embed} on the Python AI sidecar.
 */
public record EmbeddingRequestPayload(String text, String kind) {
}

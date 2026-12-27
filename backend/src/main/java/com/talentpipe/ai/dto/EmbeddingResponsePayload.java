package com.talentpipe.ai.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * Response body returned by {@code POST /api/v1/embed} on the Python AI sidecar.
 */
public record EmbeddingResponsePayload(
        List<Double> embedding,
        @JsonProperty("model_version") String modelVersion,
        int dimensions
) {
}

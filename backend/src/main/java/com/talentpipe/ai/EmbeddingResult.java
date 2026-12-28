package com.talentpipe.ai;

import java.util.Objects;

/**
 * Normalized embedding paired with the model identifier that produced it.
 */
public record EmbeddingResult(EmbeddingVector vector, String modelVersion) {

    public EmbeddingResult {
        Objects.requireNonNull(vector, "vector");
        Objects.requireNonNull(modelVersion, "modelVersion");
        if (modelVersion.isBlank()) {
            throw new IllegalArgumentException("modelVersion must not be blank");
        }
    }
}

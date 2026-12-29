package com.talentpipe.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties governing vector embedding generation and backfill.
 *
 * @param mode       {@code remote} (default), {@code stub} (non-prod deterministic), or {@code off}
 * @param model      embedding model identifier expected when persisting and querying vectors
 * @param dimensions fixed pgvector column dimensionality matching Flyway migration V34
 * @param backfill   when {@code true}, populates missing embeddings on application startup
 */
@ConfigurationProperties(prefix = "talentpipe.ai.embedding")
public record EmbeddingProperties(String mode, String model, int dimensions, boolean backfill) {

    public static final String DEFAULT_MODE = "remote";
    public static final String DEFAULT_MODEL = "gemini-embedding-001";
    public static final int DEFAULT_DIMENSIONS = 768;

    public EmbeddingProperties {
        if (mode == null || mode.isBlank()) {
            mode = DEFAULT_MODE;
        }
        if (model == null || model.isBlank()) {
            model = DEFAULT_MODEL;
        }
        if (dimensions <= 0 || dimensions > 2000) {
            dimensions = DEFAULT_DIMENSIONS;
        }
    }
}

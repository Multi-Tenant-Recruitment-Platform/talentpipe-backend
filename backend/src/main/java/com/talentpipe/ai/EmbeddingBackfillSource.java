package com.talentpipe.ai;

/**
 * Module-owned backfill hook allowing {@code PendingEmbeddingBackfill} to populate missing
 * embeddings without importing another module's repository or entity classes (DIP + OCP).
 */
public interface EmbeddingBackfillSource {

    String sourceName();

    int backfillMissing(String modelVersion, int limit);
}

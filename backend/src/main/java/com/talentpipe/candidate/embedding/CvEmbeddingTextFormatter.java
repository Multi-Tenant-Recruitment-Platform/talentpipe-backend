package com.talentpipe.candidate.embedding;

import com.talentpipe.ai.EmbeddingTextNormalizer;

/**
 * Normalizes extracted CV plain text into the canonical input used for hashing and embedding.
 */
public final class CvEmbeddingTextFormatter {

    private CvEmbeddingTextFormatter() {
        // utility
    }

    public static String format(String extractedText) {
        return EmbeddingTextNormalizer.normalize(extractedText);
    }
}

package com.talentpipe.ai;

import java.util.regex.Pattern;

/**
 * Normalizes and bounds canonical plain text prior to hashing and embedding.
 *
 * <p>Bounding to {@value #MAX_EMBEDDING_CHARS} keeps inputs within the ~2,048-token
 * limit of {@code gemini-embedding-001} without splitting UTF-16 surrogate pairs.</p>
 */
public final class EmbeddingTextNormalizer {

    public static final int MAX_EMBEDDING_CHARS = 8_000;
    private static final Pattern WHITESPACE_RUN = Pattern.compile("\\s+");

    private EmbeddingTextNormalizer() {
        // utility
    }

    public static String normalize(String rawText) {
        if (rawText == null) {
            return "";
        }
        String withoutNulls = rawText.replace("\0", "");
        String collapsed = WHITESPACE_RUN.matcher(withoutNulls).replaceAll(" ").trim();
        return truncateSafely(collapsed);
    }

    private static String truncateSafely(String text) {
        if (text.length() <= MAX_EMBEDDING_CHARS) {
            return text;
        }
        int end = Character.isHighSurrogate(text.charAt(MAX_EMBEDDING_CHARS - 1))
                ? MAX_EMBEDDING_CHARS - 1
                : MAX_EMBEDDING_CHARS;
        return text.substring(0, end).trim();
    }
}

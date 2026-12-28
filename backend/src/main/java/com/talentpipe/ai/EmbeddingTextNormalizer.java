package com.talentpipe.ai;

import java.util.Arrays;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Normalizes and bounds canonical plain text prior to hashing and embedding.
 *
 * <p>Preserves logical line breaks so downstream safety guards (line-based name redaction
 * and line-anchored prompt-injection rules) operate accurately before vectorization.</p>
 *
 * <p>Bounding to {@value #MAX_EMBEDDING_CHARS} keeps inputs within the ~2,048-token
 * limit of {@code gemini-embedding-001} without splitting UTF-16 surrogate pairs.</p>
 */
public final class EmbeddingTextNormalizer {

    public static final int MAX_EMBEDDING_CHARS = 8_000;
    private static final Pattern HORIZONTAL_WHITESPACE = Pattern.compile("[^\\S\\n]+");
    private static final Pattern EXCESS_BLANK_LINES = Pattern.compile("\\n{3,}");

    private EmbeddingTextNormalizer() {
        // utility
    }

    public static String normalize(String rawText) {
        if (rawText == null) {
            return "";
        }
        String unifiedNewlines = rawText
                .replace("\0", "")
                .replace("\r\n", "\n")
                .replace('\r', '\n');
        String collapsedLines = Arrays.stream(unifiedNewlines.split("\n", -1))
                .map(EmbeddingTextNormalizer::collapseLine)
                .collect(Collectors.joining("\n"));
        String compact = EXCESS_BLANK_LINES.matcher(collapsedLines).replaceAll("\n\n").trim();
        return truncateSafely(compact);
    }

    private static String collapseLine(String line) {
        return HORIZONTAL_WHITESPACE.matcher(line).replaceAll(" ").trim();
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

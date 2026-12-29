package com.talentpipe.common.util;

/**
 * Shared utility escaping LIKE wildcards ({@code !}, {@code %}, {@code _})
 * for parameterized {@code ESCAPE '!'} JPQL/SQL queries.
 */
public final class LikePatternEscaper {

    public static final char ESCAPE_CHAR = '!';

    private LikePatternEscaper() {
    }

    public static String escape(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        return raw.replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
    }

    public static String containsPattern(String raw) {
        return "%" + escape(raw) + "%";
    }
}

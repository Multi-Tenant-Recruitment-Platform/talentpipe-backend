package com.talentpipe.matching.scoring;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Normalizes CV text and job skill labels while keeping {@code +}, {@code #}, and internal
 * dots so tokens such as {@code C++}, {@code C#}, {@code .NET}, and {@code Next.js} stay intact.
 */
public final class SkillTextNormalizer {

    private static final Pattern NON_SKILL_CHARS = Pattern.compile("[^a-z0-9+#.\\s]");
    private static final Pattern TRAILING_DOTS = Pattern.compile("\\.+(?=\\s|$)");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private SkillTextNormalizer() {
        // utility
    }

    public static String normalize(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String lowered = text.toLowerCase(Locale.ROOT);
        String cleaned = NON_SKILL_CHARS.matcher(lowered).replaceAll(" ");
        String noTrailingDots = TRAILING_DOTS.matcher(cleaned).replaceAll(" ");
        return WHITESPACE.matcher(noTrailingDots).replaceAll(" ").trim();
    }
}

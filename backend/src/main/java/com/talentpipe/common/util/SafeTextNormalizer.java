package com.talentpipe.common.util;

import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Combines {@link HtmlSanitizer} with whitespace normalization and control-char
 * log sanitization (Sonar S5145) across free-text user inputs.
 */
@Component
public class SafeTextNormalizer {

    private static final Pattern MULTIPLE_SPACES = Pattern.compile("\\s+");
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\x00-\\x1F\\x7F]");

    private final HtmlSanitizer htmlSanitizer;

    public SafeTextNormalizer(HtmlSanitizer htmlSanitizer) {
        this.htmlSanitizer = htmlSanitizer;
    }

    public String plainText(String raw) {
        if (raw == null) {
            return null;
        }
        String sanitized = htmlSanitizer.sanitize(raw);
        if (sanitized == null) {
            return null;
        }
        return MULTIPLE_SPACES.matcher(sanitized.trim()).replaceAll(" ");
    }

    public static String forLog(String raw) {
        if (raw == null) {
            return "null";
        }
        return CONTROL_CHARS.matcher(raw).replaceAll("_");
    }
}

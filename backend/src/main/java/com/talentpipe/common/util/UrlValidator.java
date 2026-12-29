package com.talentpipe.common.util;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Set;

/**
 * Validates that a string is an {@code http}/{@code https} URL with a
 * non-empty host and no embedded userinfo or alternative scheme prefix
 * (blocking {@code javascript:}, {@code vbscript:}, {@code data:}, and {@code mailto:}).
 */
public class UrlValidator implements ConstraintValidator<ValidUrl, String> {

    private static final Set<String> ALLOWED_SCHEMES = Set.of("http", "https");
    private static final Set<String> REJECTED_PREFIXES = Set.of(
            "javascript:", "vbscript:", "data:", "file:", "ftp:", "mailto:");

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null || value.isBlank()) {
            return true;
        }
        String candidate = value.trim();
        String lower = candidate.toLowerCase(Locale.ROOT);
        if (REJECTED_PREFIXES.stream().anyMatch(lower::startsWith)) {
            return false;
        }
        if (!candidate.contains("://")) {
            candidate = "https://" + candidate;
        }
        try {
            URI uri = new URI(candidate);
            String scheme = uri.getScheme();
            if (scheme == null || !ALLOWED_SCHEMES.contains(scheme.toLowerCase(Locale.ROOT))) {
                return false;
            }
            if (uri.getRawUserInfo() != null) {
                return false;
            }
            String host = uri.getHost();
            return host != null && !host.isBlank() && host.contains(".");
        } catch (URISyntaxException e) {
            return false;
        }
    }
}

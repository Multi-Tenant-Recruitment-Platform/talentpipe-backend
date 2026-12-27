package com.talentpipe.ai;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Immutable SHA-256 content digest formatted as 64 lowercase hexadecimal characters.
 */
public record ContentHash(String value) {

    private static final Pattern HEX_SHA256 = Pattern.compile("^[0-9a-f]{64}$");

    public ContentHash {
        Objects.requireNonNull(value, "value");
        if (!HEX_SHA256.matcher(value).matches()) {
            throw new IllegalArgumentException("ContentHash must be 64 lowercase hex characters");
        }
    }
}

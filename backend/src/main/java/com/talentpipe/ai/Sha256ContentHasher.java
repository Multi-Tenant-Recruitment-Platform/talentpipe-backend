package com.talentpipe.ai;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Computes deterministic SHA-256 {@link ContentHash} values for UTF-8 text.
 */
public final class Sha256ContentHasher {

    private Sha256ContentHasher() {
        // utility
    }

    public static ContentHash hash(String canonicalText) {
        Objects.requireNonNull(canonicalText, "canonicalText");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(canonicalText.getBytes(StandardCharsets.UTF_8));
            return new ContentHash(HexFormat.of().formatHex(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 digest unavailable", ex);
        }
    }
}

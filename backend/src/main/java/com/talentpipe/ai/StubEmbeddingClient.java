package com.talentpipe.ai;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Deterministic stand-in embedding adapter for local development and tests
 * ({@code talentpipe.ai.embedding.mode=stub}). Refuses production profiles.
 *
 * <p>Uses signed feature hashing over normalized tokens so identical texts produce
 * cosine similarity {@code 1.0} and disjoint vocabularies produce values near {@code 0.0}.</p>
 */
@Component
@ConditionalOnProperty(name = "talentpipe.ai.embedding.mode", havingValue = "stub")
public class StubEmbeddingClient implements EmbeddingClient {

    public static final String MODEL_VERSION = "stub-embed-v1";
    private static final Logger log = LoggerFactory.getLogger(StubEmbeddingClient.class);
    private static final Pattern NON_TOKEN_CHARS = Pattern.compile("[^\\p{L}\\p{N}]+");

    private final int dimensions;

    public StubEmbeddingClient(EmbeddingProperties properties, Environment environment) {
        if (environment.acceptsProfiles(Profiles.of("prod", "production"))) {
            throw new IllegalStateException(
                    "talentpipe.ai.embedding.mode=stub must not run in production");
        }
        this.dimensions = properties.dimensions();
        log.warn("Using STUB embedding client ({}) — for development and testing only.", MODEL_VERSION);
    }

    @Override
    public EmbeddingResult embed(String text, EmbeddingKind kind) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(kind, "kind");
        float[] buckets = new float[dimensions];
        accumulateTokens(text, buckets);
        return new EmbeddingResult(EmbeddingVector.of(buckets, dimensions), MODEL_VERSION);
    }

    @Override
    public String configuredModelVersion() {
        return MODEL_VERSION;
    }

    private void accumulateTokens(String text, float[] buckets) {
        String[] tokens = NON_TOKEN_CHARS.split(text.toLowerCase(Locale.ROOT));
        boolean hasToken = false;
        for (String token : tokens) {
            if (!token.isEmpty()) {
                addHashedToken(token, buckets);
                hasToken = true;
            }
        }
        if (!hasToken) {
            addHashedToken(text, buckets);
        }
    }

    private void addHashedToken(String token, float[] buckets) {
        byte[] digest = sha256(token);
        int bucket = Math.floorMod(readInt(digest, 0), dimensions);
        float sign = (digest[4] & 1) == 0 ? 1.0f : -1.0f;
        buckets[bucket] += sign;
    }

    private static byte[] sha256(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 digest unavailable", ex);
        }
    }

    private static int readInt(byte[] bytes, int offset) {
        return ((bytes[offset] & 0xFF) << 24)
                | ((bytes[offset + 1] & 0xFF) << 16)
                | ((bytes[offset + 2] & 0xFF) << 8)
                | (bytes[offset + 3] & 0xFF);
    }
}

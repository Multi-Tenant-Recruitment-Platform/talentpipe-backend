package com.talentpipe.ai;

/**
 * Port isolating text embedding generation from transport and provider specifics (DIP).
 *
 * <p>Implementations may be absent when {@code talentpipe.ai.embedding.mode=off}, so
 * callers inject this interface via {@code ObjectProvider<EmbeddingClient>} and never
 * invoke it inside an open database transaction.</p>
 */
public interface EmbeddingClient {

    /**
     * Generates a normalized embedding vector for canonical plain text.
     *
     * @throws EmbeddingUnavailableException on transport, timeout, or invalid vector errors
     */
    EmbeddingResult embed(String text, EmbeddingKind kind);

    /** Returns the model identifier used for hash freshness checks before RPC calls. */
    String configuredModelVersion();
}

package com.talentpipe.ai;

/**
 * Raised when an embedding cannot be generated due to transport, timeout, or invalid vector data.
 */
public class EmbeddingUnavailableException extends RuntimeException {

    public EmbeddingUnavailableException(String message) {
        super(message);
    }

    public EmbeddingUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}

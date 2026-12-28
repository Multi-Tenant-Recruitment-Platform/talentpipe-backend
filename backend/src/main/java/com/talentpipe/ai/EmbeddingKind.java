package com.talentpipe.ai;

/**
 * Document kind sent to the AI sidecar embedding endpoint.
 */
public enum EmbeddingKind {

    CV("cv"),
    JOB("job");

    private final String wireValue;

    EmbeddingKind(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }
}

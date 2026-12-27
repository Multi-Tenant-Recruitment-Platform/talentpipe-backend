package com.talentpipe.matching;

/**
 * Similarity score bounded strictly to {@code [0.0, 1.0]}.
 */
public record MatchScore(double value) {

    public MatchScore {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("MatchScore must be finite");
        }
        value = Math.max(0.0, Math.min(1.0, value));
    }

    public static MatchScore of(double rawScore) {
        return new MatchScore(rawScore);
    }
}

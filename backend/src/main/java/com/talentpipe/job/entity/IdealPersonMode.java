package com.talentpipe.job.entity;

/**
 * How a vacancy intends to use its ideal-person profile in screening (MRP-459).
 * Stored only in this sprint; the ideal-person scorer is deferred to the next sprint.
 */
public enum IdealPersonMode {
    OFF,
    EXTRA_SCORE,
    RULE;

    public boolean isActive() {
        return this != OFF;
    }

    /** Resolves mode from request fields while keeping legacy {@code enabled} callers compatible. */
    public static IdealPersonMode resolve(IdealPersonMode requested, boolean enabled) {
        if (requested != null) {
            return requested;
        }
        return enabled ? EXTRA_SCORE : OFF;
    }
}

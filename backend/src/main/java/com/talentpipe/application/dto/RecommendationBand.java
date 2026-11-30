package com.talentpipe.application.dto;

/**
 * Threshold-based triage classification derived from a vacancy's configured
 * auto and manual thresholds.
 */
public enum RecommendationBand {
    AUTO_SHORTLIST,
    MANUAL_REVIEW,
    BELOW_THRESHOLD;

    /**
     * Resolves a classification from an overall AI score against the vacancy's
     * thresholds, or {@code null} if unscreened or neither threshold is set.
     */
    public static RecommendationBand resolve(Integer overallScore,
                                             Integer autoThreshold,
                                             Integer manualThreshold) {
        if (overallScore == null || (autoThreshold == null && manualThreshold == null)) {
            return null;
        }
        if (autoThreshold != null && overallScore >= autoThreshold) {
            return AUTO_SHORTLIST;
        }
        if (manualThreshold != null && overallScore >= manualThreshold) {
            return MANUAL_REVIEW;
        }
        return BELOW_THRESHOLD;
    }
}

package com.talentpipe.common.exception;

import java.util.UUID;

/**
 * Maps to 422 with the code {@link ErrorCode#SCORECARD_REQUIRED}. Thrown when
 * candidates would be moved to an interview stage whose scorecard has not been
 * defined, so a client can lead the recruiter to defining it.
 */
public class ScorecardRequiredException extends BusinessRuleException {

    private final UUID stageId;

    public ScorecardRequiredException(UUID stageId) {
        super("The scorecard for this interview has not been defined yet; "
                + "please define it before advancing candidates to the interview stage.");
        this.stageId = stageId;
    }

    /** The interview stage that lacks a scorecard. */
    public UUID getStageId() {
        return stageId;
    }
}

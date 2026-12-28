package com.talentpipe.interview.dto;

import java.util.UUID;

/** One scored criterion in submitted feedback; the name is a snapshot of the scorecard. */
public record InterviewFeedbackScoreResponse(
        UUID criterionId,
        String criterionName,
        int position,
        int score) {
}

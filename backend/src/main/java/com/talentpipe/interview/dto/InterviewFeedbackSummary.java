package com.talentpipe.interview.dto;

import com.talentpipe.interview.entity.InterviewResultOutcome;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * How many of the interview's panel have answered, and once everyone has, the
 * averaged score against the round's pass mark. {@code averageScore} is on the
 * same 0-100 scale as the vacancy's benchmarks.
 */
public record InterviewFeedbackSummary(
        int submittedCount,
        int panelCount,
        boolean complete,
        BigDecimal averageScore,
        Integer passMark,
        InterviewResultOutcome outcome,
        Instant recordedAt) {
}

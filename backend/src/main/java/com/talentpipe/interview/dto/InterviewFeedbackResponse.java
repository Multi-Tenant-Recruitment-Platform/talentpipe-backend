package com.talentpipe.interview.dto;

import com.talentpipe.interview.entity.InterviewRecommendation;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One panel member's submitted feedback.
 *
 * @param averageScore this interviewer's mean criterion score on the 0-100 scale
 */
public record InterviewFeedbackResponse(
        UUID id,
        UUID interviewerId,
        String interviewerName,
        InterviewRecommendation recommendation,
        String notes,
        Instant submittedAt,
        BigDecimal averageScore,
        List<InterviewFeedbackScoreResponse> scores) {
}

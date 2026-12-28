package com.talentpipe.interview.dto;

import com.talentpipe.auth.dto.MemberSummary;
import com.talentpipe.interview.entity.InterviewLocationType;
import com.talentpipe.interview.entity.InterviewStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/**
 * One interview as the company's applicants screens see it.
 *
 * <p>Contains the candidate-facing schedule details plus the panel, change
 * history, submitted feedback and the averaged result. AI scores live only on
 * the applicant review response; the interview score here never mixes with it.</p>
 */
public record InterviewResponse(
        UUID id,
        UUID applicationId,
        UUID jobId,
        UUID stageId,
        String roundName,
        int roundPosition,
        Integer passMark,
        Instant startAt,
        Instant endAt,
        LocalDate date,
        LocalTime time,
        int durationMinutes,
        String timeZone,
        InterviewLocationType locationType,
        String location,
        InterviewStatus status,
        UUID createdBy,
        String createdByName,
        Instant createdAt,
        Instant updatedAt,
        Instant cancelledAt,
        List<MemberSummary> panel,
        List<InterviewHistoryEntry> history,
        List<InterviewFeedbackResponse> feedback,
        InterviewFeedbackSummary feedbackSummary,
        boolean myFeedbackSubmitted) {
}

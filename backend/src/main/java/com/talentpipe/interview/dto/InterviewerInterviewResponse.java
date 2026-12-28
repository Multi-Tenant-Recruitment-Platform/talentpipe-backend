package com.talentpipe.interview.dto;

import com.talentpipe.interview.entity.InterviewLocationType;
import com.talentpipe.interview.entity.InterviewResultOutcome;
import com.talentpipe.interview.entity.InterviewStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

/**
 * One interview the signed-in company member is on the panel of. The candidate
 * name follows blind-hiring rules; contact details are never included.
 */
public record InterviewerInterviewResponse(
        UUID id,
        UUID applicationId,
        UUID jobId,
        String jobTitle,
        String candidateName,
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
        boolean feedbackSubmitted,
        boolean feedbackComplete,
        InterviewResultOutcome resultOutcome) {
}

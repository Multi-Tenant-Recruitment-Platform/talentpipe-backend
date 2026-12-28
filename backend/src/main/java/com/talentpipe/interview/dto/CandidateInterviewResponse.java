package com.talentpipe.interview.dto;

import com.talentpipe.interview.entity.InterviewLocationType;
import com.talentpipe.interview.entity.InterviewStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/**
 * One of the signed-in candidate's own interviews. Deliberately carries no
 * interviewer notes, criterion scores, recommendation or pass/fail result.
 */
public record CandidateInterviewResponse(
        UUID id,
        UUID applicationId,
        UUID jobId,
        String jobTitle,
        UUID stageId,
        String roundName,
        int roundPosition,
        Instant startAt,
        Instant endAt,
        LocalDate date,
        LocalTime time,
        int durationMinutes,
        String timeZone,
        InterviewLocationType locationType,
        String location,
        InterviewStatus status,
        Instant updatedAt,
        List<PanelMemberName> panel) {
}

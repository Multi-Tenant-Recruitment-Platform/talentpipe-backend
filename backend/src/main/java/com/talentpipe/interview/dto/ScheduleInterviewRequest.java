package com.talentpipe.interview.dto;

import com.talentpipe.interview.entity.InterviewLocationType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/**
 * Books a candidate's interview in one round of their vacancy.
 *
 * @param stageId         the interview round's stage id, belonging to the candidate's vacancy
 * @param date            local date in {@code timeZone}
 * @param time            local start time in {@code timeZone}
 * @param timeZone        IANA zone id, e.g. {@code Asia/Colombo}
 * @param durationMinutes defaults to 60 when omitted
 * @param locationType    IN_PERSON or ONLINE
 * @param location        the address or the http(s) meeting link
 * @param panelUserIds    interviewers chosen from the round's configured panel
 */
public record ScheduleInterviewRequest(
        @NotNull UUID stageId,
        @NotNull LocalDate date,
        @NotNull LocalTime time,
        @NotBlank @Size(max = 64) String timeZone,
        @Min(15) @Max(480) Integer durationMinutes,
        @NotNull InterviewLocationType locationType,
        @NotBlank @Size(max = 500) String location,
        @NotEmpty @Size(max = 10) List<@NotNull UUID> panelUserIds) {
}

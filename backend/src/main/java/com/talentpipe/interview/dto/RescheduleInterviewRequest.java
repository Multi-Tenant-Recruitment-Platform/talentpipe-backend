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

/** Moves an existing interview to a new time, place and/or panel. The round stays the same. */
public record RescheduleInterviewRequest(
        @NotNull LocalDate date,
        @NotNull LocalTime time,
        @NotBlank @Size(max = 64) String timeZone,
        @Min(15) @Max(480) Integer durationMinutes,
        @NotNull InterviewLocationType locationType,
        @NotBlank @Size(max = 500) String location,
        @NotEmpty @Size(max = 10) List<@NotNull UUID> panelUserIds) {
}

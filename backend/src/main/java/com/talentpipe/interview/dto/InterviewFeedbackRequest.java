package com.talentpipe.interview.dto;

import com.talentpipe.interview.entity.InterviewRecommendation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * One panel member's feedback: every criterion scored out of 10, notes and a
 * recommendation. Submitted once and never changed.
 */
public record InterviewFeedbackRequest(
        @NotNull InterviewRecommendation recommendation,
        @Size(max = 4000) String notes,
        @NotEmpty @Size(max = 20) List<@Valid CriterionScoreRequest> scores) {

    public record CriterionScoreRequest(
            @NotNull UUID criterionId,
            @NotNull @Min(0) @Max(10) Integer score) {
    }
}

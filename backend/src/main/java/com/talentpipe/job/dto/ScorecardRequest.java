package com.talentpipe.job.dto;

import com.talentpipe.job.entity.InterviewScorecard;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * An interview round's whole scorecard, replacing the one it had
 * ({@code PUT /jobs/{jobId}/stages/{stageId}/scorecard}).
 *
 * @param criteria what the interviewers rate, in order: 1 to {@value InterviewScorecard#MAX_CRITERIA},
 *                 with different names (ignoring case and surrounding spaces)
 */
public record ScorecardRequest(

        @NotNull(message = EMPTY)
        @Size(min = InterviewScorecard.MIN_CRITERIA, max = InterviewScorecard.MAX_CRITERIA, message = COUNT)
        @UniqueCriterionNames
        List<@Valid @NotNull(message = "Every criterion needs a name.") Criterion> criteria) {

    public static final int MAX_NAME = 80;
    public static final int MAX_GUIDANCE = 300;

    static final String EMPTY = "Add at least one criterion.";
    static final String COUNT = "A scorecard needs between " + InterviewScorecard.MIN_CRITERIA + " and "
            + InterviewScorecard.MAX_CRITERIA + " criteria.";
    static final String OUT_OF_10 = "Each criterion is scored out of " + InterviewScorecard.MAX_SCORE + ".";

    /**
     * @param name     what is rated, e.g. "Problem solving"
     * @param guidance optional notes for the interviewer on what a strong answer looks like
     * @param maxScore optional; every criterion is scored out of {@value InterviewScorecard#MAX_SCORE},
     *                 so when it is sent it must be exactly that
     */
    public record Criterion(
            @NotBlank(message = "Give every criterion a name.")
            @Size(max = MAX_NAME, message = "Keep each criterion name to " + MAX_NAME + " characters.")
            String name,

            @Size(max = MAX_GUIDANCE, message = "Keep guidance to " + MAX_GUIDANCE + " characters.")
            String guidance,

            @Min(value = InterviewScorecard.MAX_SCORE, message = OUT_OF_10)
            @Max(value = InterviewScorecard.MAX_SCORE, message = OUT_OF_10)
            Integer maxScore) {
    }
}

package com.talentpipe.application.dto;

import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.entity.CriterionScore;
import com.talentpipe.application.entity.ScreeningStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Recruiter-facing application view enriched with candidate metadata and AI
 * screening results. Never exposes entity internals, raw CV text, or
 * {@code tenantId}.
 */
public record ScoredApplicationResponse(
        UUID id,
        UUID jobId,
        ApplicationStatus status,
        Instant appliedAt,
        ApplicantView applicant,
        ScreeningDetail screening
) {

    /** Applicant identity block, anonymized when blind mode is active. */
    public record ApplicantView(
            UUID id,
            String name,
            String email
    ) {
    }

    /** AI evaluation summary and per-criterion rationale. */
    public record ScreeningDetail(
            ScreeningStatus status,
            Integer overallScore,
            RecommendationBand recommendationBand,
            String summary,
            List<String> strengths,
            List<String> gaps,
            List<CriterionScore> criterionScores,
            String modelVersion,
            String promptVersion,
            Boolean cached,
            String failureReason,
            Instant scoredAt
    ) {

        /** Placeholder when auto AI screening is disabled and no manual rescore ran. */
        public static ScreeningDetail unscreened() {
            return new ScreeningDetail(
                    null, null, null, null,
                    List.of(), List.of(), List.of(),
                    null, null, null, null, null);
        }
    }
}

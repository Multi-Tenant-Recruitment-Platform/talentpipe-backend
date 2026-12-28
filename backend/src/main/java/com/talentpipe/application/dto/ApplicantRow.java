package com.talentpipe.application.dto;

import com.talentpipe.application.entity.ReviewStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One applicant in a vacancy's applicant list.
 *
 * @param candidateName the candidate's name, or "Applicant #n" in blind mode
 * @param email         null in blind mode
 * @param score         0 to 100 hybrid score; null until embeddings exist
 * @param semanticMatch 0 to 100 calibrated vector similarity; null until embeddings exist
 * @param scoreStatus   PENDING (not scored yet) or SCORED
 * @param matchedSkills job skill labels found in the CV (safe in blind mode)
 * @param missingSkills job skill labels absent from the CV (safe in blind mode)
 * @param currentStage  null when the vacancy does not run on a pipeline
 */
public record ApplicantRow(
        UUID applicationId,
        String candidateName,
        String email,
        Instant appliedAt,
        Integer score,
        Integer semanticMatch,
        String scoreStatus,
        ReviewStatus reviewStatus,
        List<String> matchedSkills,
        List<String> missingSkills,
        StageRef currentStage) {

    public ApplicantRow {
        matchedSkills = matchedSkills == null ? List.of() : List.copyOf(matchedSkills);
        missingSkills = missingSkills == null ? List.of() : List.copyOf(missingSkills);
    }

    /** A stage of the vacancy's pipeline. */
    public record StageRef(UUID id, String name, String type) {
    }
}

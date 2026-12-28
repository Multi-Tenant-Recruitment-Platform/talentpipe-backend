package com.talentpipe.matching.scoring;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Persisted hybrid match score read consistently by the applicants list, review panel,
 * and pipeline board.
 */
public record StoredApplicationScore(
        UUID applicationId,
        int finalScore,
        int semanticMatch,
        double rawScore,
        String modelVersion,
        List<String> matchedSkills,
        List<String> missingSkills,
        Instant scoredAt) {

    public StoredApplicationScore {
        matchedSkills = matchedSkills == null ? List.of() : List.copyOf(matchedSkills);
        missingSkills = missingSkills == null ? List.of() : List.copyOf(missingSkills);
    }
}

package com.talentpipe.matching.dto;

import com.talentpipe.matching.CvMatchSource;
import java.util.List;
import java.util.UUID;

/**
 * Hybrid CV-to-job match DTO combining calibrated {@code pgvector} similarity and deterministic
 * skill coverage. Deliberately omits CV text and PII.
 */
public record CvJobMatchResponse(
        UUID jobId,
        UUID cvId,
        UUID candidateId,
        double score,
        double rawScore,
        String modelVersion,
        CvMatchSource source,
        List<String> matchedSkills,
        List<String> missingSkills
) {

    public CvJobMatchResponse {
        matchedSkills = matchedSkills == null ? List.of() : List.copyOf(matchedSkills);
        missingSkills = missingSkills == null ? List.of() : List.copyOf(missingSkills);
    }
}

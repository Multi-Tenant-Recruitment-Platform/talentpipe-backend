package com.talentpipe.matching;

import com.talentpipe.matching.dto.CvJobMatchResponse;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Port isolating PostgreSQL {@code pgvector} similarity queries behind explicit tenant scoping.
 */
public interface SimilarityQueryPort {

    record ApplicationVectorScore(
            int finalScore,
            int semanticMatch,
            double rawScore,
            String modelVersion,
            Instant scoredAt,
            List<String> matchedSkills,
            List<String> missingSkills) {

        public ApplicationVectorScore {
            matchedSkills = matchedSkills == null ? List.of() : List.copyOf(matchedSkills);
            missingSkills = missingSkills == null ? List.of() : List.copyOf(missingSkills);
        }
    }

    Optional<CvJobMatchResponse> compareEligible(UUID tenantId, UUID jobId, UUID cvId);

    List<CvJobMatchResponse> rankEligible(UUID tenantId, UUID jobId, int limit);

    /** Computes the live hybrid score for an application's pinned CV (including closed/archived jobs). */
    Optional<ApplicationVectorScore> findApplicationScore(UUID tenantId, UUID jobId, UUID cvId);
}

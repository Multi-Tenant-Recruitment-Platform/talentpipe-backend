package com.talentpipe.matching.dto;

import com.talentpipe.matching.CvMatchSource;
import java.util.UUID;

/**
 * Similarity score DTO returned for a CV-to-job comparison. Deliberately omits CV text and PII.
 */
public record CvJobMatchResponse(
        UUID jobId,
        UUID cvId,
        UUID candidateId,
        double score,
        String modelVersion,
        CvMatchSource source
) {
}

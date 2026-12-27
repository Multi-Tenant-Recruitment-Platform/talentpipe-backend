package com.talentpipe.matching.dto;

import java.util.List;
import java.util.UUID;

/**
 * Ranked list of eligible CV matches for a published vacancy.
 */
public record CvJobMatchListResponse(UUID jobId, List<CvJobMatchResponse> matches) {
}

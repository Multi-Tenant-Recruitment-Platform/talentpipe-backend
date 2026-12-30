package com.talentpipe.matching.scoring;

import java.util.UUID;

/**
 * Published after {@code application_match_scores} upserts a hybrid score for an application.
 * Carries identifiers only.
 */
public record ApplicationMatchScoreUpdatedEvent(UUID applicationId, UUID tenantId) {
}

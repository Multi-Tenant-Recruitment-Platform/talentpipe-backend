package com.talentpipe.matching;

import java.util.Optional;
import java.util.UUID;

/**
 * Internal comparison port for background workflows that already hold a verified tenant id.
 */
public interface InternalApplicationMatchingPort {

    Optional<MatchScore> compareForTenant(UUID tenantId, UUID jobId, UUID cvId);
}

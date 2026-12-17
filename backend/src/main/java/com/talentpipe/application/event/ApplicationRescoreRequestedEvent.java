package com.talentpipe.application.event;

import java.util.UUID;

/**
 * Domain event published when a recruiter explicitly requests re-evaluation
 * of an application's AI screening score.
 */
public record ApplicationRescoreRequestedEvent(UUID applicationId, UUID tenantId) {
}

package com.talentpipe.application.event;

import java.util.UUID;

/**
 * Domain event published when a candidate submits an application to a vacancy
 * with AI screening enabled.
 */
public record ApplicationSubmittedEvent(UUID applicationId, UUID tenantId) {
}

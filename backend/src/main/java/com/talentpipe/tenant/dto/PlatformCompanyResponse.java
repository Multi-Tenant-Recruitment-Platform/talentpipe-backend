package com.talentpipe.tenant.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * One company as the platform administrator's company list shows it. Deliberately
 * carries no candidate or user personal data.
 */
public record PlatformCompanyResponse(
        UUID id,
        String name,
        String subdomain,
        String planTier,
        String status,
        Instant createdAt,
        String lastAction,
        String lastReason,
        Instant lastChangedAt,
        UUID lastActorId) {
}

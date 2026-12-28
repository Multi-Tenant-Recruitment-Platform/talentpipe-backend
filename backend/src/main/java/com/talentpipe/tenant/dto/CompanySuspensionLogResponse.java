package com.talentpipe.tenant.dto;

import com.talentpipe.tenant.entity.SuspensionAction;
import java.time.Instant;
import java.util.UUID;

/** One platform-admin action recorded against a company. */
public record CompanySuspensionLogResponse(
        UUID id,
        UUID tenantId,
        SuspensionAction action,
        String reason,
        UUID actorUserId,
        Instant occurredAt) {
}

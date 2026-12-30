package com.talentpipe.application.entity;

import java.time.Instant;
import java.util.UUID;

/**
 * Parameters for overriding an automated screening decision ({@code AUTO_REJECTED} or {@code AUTO_ADVANCED}).
 */
public record DecisionOverrideCommand(
        ReviewStatus targetStatus,
        UUID targetStageId,
        UUID actorUserId,
        String reason,
        Instant at) {
}

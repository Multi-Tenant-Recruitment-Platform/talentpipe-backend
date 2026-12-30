package com.talentpipe.application.dto;

import com.talentpipe.candidate.dto.CvWarningResponse;
import java.time.Instant;
import java.util.UUID;

public record ApplicationResponse(
        UUID id,
        UUID jobId,
        UUID candidateId,
        UUID tenantId,
        String jobTitle,
        String status,
        Instant createdAt,
        Instant updatedAt,
        Instant withdrawnAt,
        UUID currentStageId,
        String currentStageName,
        String currentStageType,
        CvWarningResponse cvWarning
) {
}

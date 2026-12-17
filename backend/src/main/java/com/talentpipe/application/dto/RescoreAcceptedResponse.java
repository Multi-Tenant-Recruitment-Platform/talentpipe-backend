package com.talentpipe.application.dto;

import com.talentpipe.application.entity.ScreeningStatus;
import java.util.UUID;

/**
 * Response returned when an asynchronous re-screening request is accepted.
 */
public record RescoreAcceptedResponse(
        UUID applicationId,
        ScreeningStatus screeningStatus
) {
}

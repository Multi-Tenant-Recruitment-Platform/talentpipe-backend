package com.talentpipe.application.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * Moves several of a vacancy's applicants to one stage together.
 *
 * @param stageId        a stage of the vacancy's pipeline
 * @param applicationIds the applicants, at most {@value #MAX_APPLICATIONS}; a repeated id counts once
 */
public record BulkMoveRequest(
        @NotNull UUID stageId,
        @NotEmpty(message = "Select at least one candidate.")
        @Size(max = MAX_APPLICATIONS, message = "You can move up to " + MAX_APPLICATIONS + " candidates at a time.")
        List<@NotNull UUID> applicationIds
) {

    public static final int MAX_APPLICATIONS = 50;
}

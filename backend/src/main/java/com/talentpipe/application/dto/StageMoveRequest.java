package com.talentpipe.application.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

/**
 * Moves an applicant to another stage of their vacancy's pipeline.
 *
 * @param stageId the target stage; must belong to the applicant's vacancy
 * @param version the application's version as the caller saw it; a stale one answers 409
 */
public record StageMoveRequest(@NotNull UUID stageId, @NotNull @PositiveOrZero Long version) {
}

package com.talentpipe.application.dto;

import java.util.List;
import java.util.UUID;

/**
 * What a bulk move did.
 *
 * @param stageId          the stage the applicants are now in
 * @param movedIds         the applications that moved; each has one new history entry
 * @param alreadyInStageIds the selected applications that were there already, left untouched
 */
public record BulkMoveResponse(UUID stageId, List<UUID> movedIds, List<UUID> alreadyInStageIds) {
}

package com.talentpipe.job.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * An interview round's scorecard. No criteria means none has been defined
 * yet, and candidates cannot move into the round.
 *
 * @param stageId   the interview round
 * @param stageName its name, for the editor's title
 * @param maxScore  what every criterion is scored out of
 * @param updatedAt when it was last saved; {@code null} while none is defined
 */
public record ScorecardResponse(UUID stageId, String stageName, int maxScore, List<Criterion> criteria,
                                Instant updatedAt) {

    /** One criterion, in the order the interviewers see it. */
    public record Criterion(UUID id, int position, String name, String guidance, int maxScore) {
    }
}

package com.talentpipe.job.dto;

import java.util.UUID;

/**
 * Whether one interview round of a vacancy has its scorecard, for the job
 * page's "Defined" / "Missing" list.
 *
 * @param stageId        the interview round
 * @param stageName      its name
 * @param position       its place in the vacancy's pipeline
 * @param defined        whether its scorecard exists; candidates can only move into it when it does
 * @param criterionCount how many criteria it has; 0 when it is not defined
 */
public record ScorecardSummary(UUID stageId, String stageName, int position, boolean defined, int criterionCount) {
}

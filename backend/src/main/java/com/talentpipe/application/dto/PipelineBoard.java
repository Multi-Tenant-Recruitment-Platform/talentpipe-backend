package com.talentpipe.application.dto;

import com.talentpipe.application.entity.ReviewStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A vacancy's live pipeline board: its stages and every applicant on them.
 *
 * <p>The board only shows where candidates are; the server moves them
 * ({@code PATCH /applications/{id}/stage}) and records the history. In blind
 * mode candidate names are hidden until the applicant reaches the Onboard
 * stage, so the card's label is the same "Applicant #n" the applicant list
 * uses until then.</p>
 *
 * @param blind          effective blind mode (vacancy or company setting)
 * @param thresholds     the bands scores are judged against (defaults when the vacancy has none)
 * @param lastChangedAt  when anything about these applications, scores or history last changed
 * @param stages         every stage of the vacancy, in pipeline order
 * @param cards          applicants; highest AI score first within each stage
 * @param inactiveCount  rejected and withdrawn applicants, whether or not their cards were returned
 */
public record PipelineBoard(
        UUID jobId,
        boolean blind,
        ApplicantPage.Thresholds thresholds,
        Instant lastChangedAt,
        List<Column> stages,
        List<Card> cards,
        long inactiveCount) {

    /**
     * One stage column.
     *
     * @param type             POST_APPLICATION, SCREENING, INTERVIEW or ONBOARD
     * @param count            active applicants currently on this stage
     * @param scorecardDefined interview rounds only: whether the round has its scorecard; null otherwise
     */
    public record Column(UUID id, String name, String type, int position, int count, Boolean scorecardDefined) {
    }

    /**
     * One applicant on the board.
     *
     * @param candidateName  real name outside blind mode or on the Onboard stage; "Applicant #n" otherwise
     * @param score          0-100, null until scored or when screening failed
     * @param scoreStatus    PENDING, SCORED or SCORING_FAILED
     * @param reviewStatus   review status the board groups by
     * @param status         candidate-facing status
     * @param stageEnteredAt when the applicant entered their current stage; null when never placed on a stage
     * @param semanticMatch  optional meaning-match score; null until the embeddings pipeline supplies it
     */
    public record Card(
            UUID applicationId,
            String candidateName,
            Integer score,
            String scoreStatus,
            ReviewStatus reviewStatus,
            String status,
            Instant appliedAt,
            UUID stageId,
            long version,
            Double semanticMatch,
            Instant stageEnteredAt) {
    }
}

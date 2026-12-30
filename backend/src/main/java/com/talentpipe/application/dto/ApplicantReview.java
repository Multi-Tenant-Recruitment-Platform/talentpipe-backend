package com.talentpipe.application.dto;

import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.candidate.dto.CandidateCvDetailsResponse;
import com.talentpipe.candidate.dto.CvWarningResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One application, everything the recruiter's applicant panel shows: who
 * applied, how they scored and why, their CV, structured CV details, where they
 * are in the vacancy's pipeline, and what has happened to the application so far.
 *
 * @param score     null when the application has no screening yet
 * @param cv        null when they applied without a CV
 * @param cvDetails extracted or candidate-edited CV details (blind-masked until Onboard), or null
 * @param cvWarning warning when fallback extraction found no readable text, or null
 * @param history   oldest first
 */
public record ApplicantReview(
        Candidate candidate,
        Application application,
        Score score,
        ApplicantPage.Thresholds thresholds,
        List<Stage> stages,
        UUID currentStageId,
        List<HistoryEntry> history,
        Cv cv,
        CandidateCvDetailsResponse cvDetails,
        CvWarningResponse cvWarning) {

    /**
     * In blind mode the name is "Applicant #n" and the contact details are null.
     *
     * @param location the candidate's address
     */
    public record Candidate(String name, String email, String phone, String location) {
    }

    /**
     * @param status    the older status the candidate sees (APPLIED, IN_REVIEW, …)
     * @param decidedAt when a recruiter last decided; null until one did
     * @param version   sent back with a decision, so one made on a stale copy is refused (409)
     */
    public record Application(UUID id, Instant appliedAt, String status, ReviewStatus reviewStatus,
                              Instant decidedAt, long version, Vacancy vacancy) {
    }

    public record Vacancy(UUID id, String title, String status, boolean blindMode) {
    }

    /**
     * Stored hybrid score combining calibrated {@code pgvector} similarity and deterministic
     * skill/tool coverage, read from {@code application_match_scores}.
     *
     * @param status  SCORED when both embeddings share the same model version
     * @param outcome AUTO_ADVANCED, MANUAL_REVIEW or AUTO_REJECTED relative to current thresholds
     */
    public record Score(String status, Integer overallScore, Integer semanticMatch, String outcome,
                        Integer autoThresholdUsed, Integer manualThresholdUsed, String modelVersion,
                        Instant scoredAt, List<String> matchedSkills, List<String> missingSkills) {

        public Score {
            matchedSkills = matchedSkills == null ? List.of() : List.copyOf(matchedSkills);
            missingSkills = missingSkills == null ? List.of() : List.copyOf(missingSkills);
        }
    }

    /**
     * @param benchmark the pass mark of an interview round; {@code null} for
     *                  every other stage or when none was set
     */
    public record Stage(UUID id, String name, String type, int position, Integer benchmark) {
    }

    /**
     * One line of the application's history.
     *
     * @param actorName         who did it; null for the system
     * @param score             the score, on a screening line
     * @param heldForScorecard  true when AI auto-advance was held in screening
     *                          because the interview round had no scorecard yet
     * @param origin            whether the line came from the system, AI screening, or a recruiter
     */
    public record HistoryEntry(String type, Instant at, String fromStage, String toStage,
                               ReviewStatus fromReviewStatus, ReviewStatus toReviewStatus,
                               String actorName, String reason, Integer score, boolean heldForScorecard,
                               HistoryOrigin origin) {
    }

    /**
     * In blind mode the original file can't be opened and its name is hidden,
     * since both usually say who the candidate is.
     *
     * @param maskedText the CV's text with name, contact details and schools masked; only in
     *                   blind mode, and null there too while the CV has no readable text
     */
    public record Cv(String fileName, String mimeType, long sizeBytes, String maskedText) {
    }
}

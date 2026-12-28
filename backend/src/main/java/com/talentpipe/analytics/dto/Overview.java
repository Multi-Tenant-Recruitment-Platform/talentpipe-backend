package com.talentpipe.analytics.dto;

import com.talentpipe.application.dto.ApplicantPage.Thresholds;
import com.talentpipe.application.dto.HistoryOrigin;
import com.talentpipe.application.entity.StageEventType;
import com.talentpipe.pipeline.entity.StageType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * How the caller's hiring stands right now, for the Overview page.
 *
 * <p>Applicant figures cover published vacancies only. {@code stages} always
 * adds up to {@code applicants.active}, and its interview count is
 * {@code applicants.inInterview}.</p>
 *
 * @param scope         whether the figures are the whole company's or only the caller's vacancies
 * @param stages        active applicants per kind of stage, in pipeline order, zeros included
 * @param topCandidates the highest match scores among applicants nobody has decided on yet
 * @param interviews    applicants in an interview round now: the caller's own rounds first, then the longest waiting
 * @param activity      what happened to applicants of published and closed vacancies, newest first
 */
public record Overview(
        Scope scope,
        Jobs jobs,
        Applicants applicants,
        List<StageCount> stages,
        List<TopCandidate> topCandidates,
        List<InterviewCandidate> interviews,
        List<Activity> activity) {

    /**
     * Two permissions, so two answers: a role may see every applicant but not
     * every vacancy, or the other way round.
     */
    public record Scope(boolean allJobs, boolean allApplicants) {
    }

    /** @param total vacancies in any state, archived included: zero means none was ever created */
    public record Jobs(long open, long drafts, long total) {
    }

    /** @param active neither rejected nor withdrawn */
    public record Applicants(long active, long awaitingReview, long inInterview, long rejected, long withdrawn) {
    }

    public record StageCount(StageType type, long count) {
    }

    /**
     * An applicant as a row names them.
     *
     * @param name  the candidate's name, or "Applicant #n" while blind mode hides it
     * @param blind whether {@code name} is that label
     */
    public record Person(UUID applicationId, UUID jobId, String jobTitle, String name, boolean blind) {
    }

    public record TopCandidate(Person person, int score, Thresholds thresholds, Instant appliedAt) {
    }

    /**
     * @param interviewers names of the round's panel; there are no interview dates to show
     * @param yours        the caller is on that panel
     * @param since        when the applicant entered the round
     */
    public record InterviewCandidate(Person person, String stageName, List<String> interviewers, boolean yours,
                                     Instant since) {
    }

    /**
     * @param toStage   the stage it moved the applicant to, if any
     * @param toStatus  the status a {@code STATUS_CHANGED} set
     * @param actorName the company member who did it; null for the candidate or the platform
     */
    public record Activity(UUID id, Person person, StageEventType type, String toStage, String toStatus,
                           String actorName, HistoryOrigin origin, Instant at) {
    }
}

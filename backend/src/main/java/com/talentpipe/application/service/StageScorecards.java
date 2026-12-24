package com.talentpipe.application.service;

import com.talentpipe.common.exception.ScorecardRequiredException;
import com.talentpipe.job.entity.InterviewScorecard;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.repository.InterviewScorecardRepository;
import com.talentpipe.pipeline.entity.StageType;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Whether an interview stage has the scorecard its interviewers will fill in.
 * Nobody may be moved to an interview stage without one.
 *
 * <p>The one check every move into an interview round goes through: a
 * recruiter sending someone to interview, a bulk move, and the screening's
 * auto-advance (which holds the applicant in screening instead of failing).
 * Scorecards are defined per round (V32, {@code InterviewScorecardService});
 * a scorecard always has at least one criterion, so its row existing is the
 * whole answer.</p>
 */
@Component
public class StageScorecards {

    private final InterviewScorecardRepository scorecards;

    public StageScorecards(InterviewScorecardRepository scorecards) {
        this.scorecards = scorecards;
    }

    /** Whether the stage is an interview round with its scorecard defined. Never true for other stages. */
    public boolean isDefinedFor(JobStage interviewStage) {
        return interviewStage != null
                && interviewStage.getStageType() == StageType.INTERVIEW
                && scorecards.existsByJobStageId(interviewStage.getId());
    }

    /** The interview stages of {@code jobId} that already have a scorecard. */
    public Set<UUID> definedStageIds(UUID jobId) {
        return scorecards.findAllByJobId(jobId).stream()
                .map(InterviewScorecard::getJobStageId)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Refuses a move into the stage when it is an interview round without a
     * scorecard. Any other stage may always be entered.
     *
     * @throws ScorecardRequiredException (422 {@code SCORECARD_REQUIRED}) with the agreed message
     */
    public void requireDefinedBeforeEntering(JobStage stage) {
        if (stage != null && stage.getStageType() == StageType.INTERVIEW && !isDefinedFor(stage)) {
            throw new ScorecardRequiredException(stage.getId());
        }
    }
}

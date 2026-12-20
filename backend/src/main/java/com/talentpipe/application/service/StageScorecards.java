package com.talentpipe.application.service;

import com.talentpipe.job.entity.JobStage;
import org.springframework.stereotype.Component;

/**
 * Whether an interview stage has the scorecard its interviewers will fill in.
 * Nobody may be moved to an interview stage without one.
 *
 * <p>Scorecards cannot be defined yet (S8 interview scorecards), so the answer
 * is always no. That refuses moves to interview rather than letting them
 * through unchecked. When scorecards are stored, look one up here by the
 * stage; nothing else has to change.</p>
 */
@Component
public class StageScorecards {

    public boolean isDefinedFor(JobStage interviewStage) {
        return false;
    }
}

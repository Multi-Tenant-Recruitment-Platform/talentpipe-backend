package com.talentpipe.job.repository;

import com.talentpipe.job.entity.InterviewScorecard;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * The scorecards of vacancies' interview rounds. Callers load the vacancy
 * through {@code VacancyAccess} first, so a lookup by vacancy id is already
 * scoped to what the caller may see; the ORM tenant filter scopes it again.
 */
public interface InterviewScorecardRepository extends JpaRepository<InterviewScorecard, UUID> {

    /** The scorecard of one interview round, if it has one. */
    Optional<InterviewScorecard> findByJobStageId(UUID jobStageId);

    /** Whether one interview round has a scorecard. */
    boolean existsByJobStageId(UUID jobStageId);

    /** Every scorecard of one vacancy. */
    List<InterviewScorecard> findAllByJobId(UUID jobId);
}

package com.talentpipe.job.repository;

import com.talentpipe.job.entity.InterviewScorecardCriterion;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** The criteria of interview scorecards. */
public interface InterviewScorecardCriterionRepository extends JpaRepository<InterviewScorecardCriterion, UUID> {

    /** One scorecard's criteria, first to last. */
    List<InterviewScorecardCriterion> findAllByScorecardIdOrderByPositionAsc(UUID scorecardId);

    /** The criteria of several scorecards, for counting them. */
    List<InterviewScorecardCriterion> findAllByScorecardIdIn(Collection<UUID> scorecardIds);

    /**
     * Removes every criterion of one scorecard, straight away.
     *
     * <p>A bulk delete rather than removing entities, because Hibernate flushes
     * inserts before deletes: replacing "Communication" with "communication"
     * would otherwise hit the unique name index before the old row is gone.</p>
     */
    @Modifying(flushAutomatically = true)
    @Query("delete from InterviewScorecardCriterion c where c.scorecardId = :scorecardId")
    void deleteAllOfScorecard(@Param("scorecardId") UUID scorecardId);
}

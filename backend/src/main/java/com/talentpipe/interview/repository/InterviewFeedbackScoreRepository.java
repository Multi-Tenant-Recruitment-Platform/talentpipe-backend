package com.talentpipe.interview.repository;

import com.talentpipe.interview.entity.InterviewFeedbackScore;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Criterion scores inside submitted interview feedback (V37). */
public interface InterviewFeedbackScoreRepository extends JpaRepository<InterviewFeedbackScore, UUID> {

    List<InterviewFeedbackScore> findAllByFeedbackIdOrderByPositionAsc(UUID feedbackId);

    List<InterviewFeedbackScore> findAllByFeedbackIdInOrderByFeedbackIdAscPositionAsc(Collection<UUID> feedbackIds);
}

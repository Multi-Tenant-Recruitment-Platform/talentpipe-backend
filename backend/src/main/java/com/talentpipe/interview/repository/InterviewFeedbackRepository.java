package com.talentpipe.interview.repository;

import com.talentpipe.interview.entity.InterviewFeedback;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Submitted interviewer feedback (V37). */
public interface InterviewFeedbackRepository extends JpaRepository<InterviewFeedback, UUID> {

    List<InterviewFeedback> findAllByInterviewId(UUID interviewId);

    List<InterviewFeedback> findAllByInterviewIdIn(Collection<UUID> interviewIds);

    boolean existsByInterviewIdAndInterviewerUserId(UUID interviewId, UUID interviewerUserId);

    Optional<InterviewFeedback> findByInterviewIdAndInterviewerUserId(UUID interviewId, UUID interviewerUserId);
}

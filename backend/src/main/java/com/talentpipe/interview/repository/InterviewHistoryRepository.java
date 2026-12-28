package com.talentpipe.interview.repository;

import com.talentpipe.interview.entity.InterviewHistory;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Recorded changes to interviews (V36). Append-only. */
public interface InterviewHistoryRepository extends JpaRepository<InterviewHistory, UUID> {

    List<InterviewHistory> findAllByInterviewIdOrderByCreatedAtDescIdDesc(UUID interviewId);

    List<InterviewHistory> findAllByInterviewIdInOrderByCreatedAtDescIdDesc(Collection<UUID> interviewIds);
}

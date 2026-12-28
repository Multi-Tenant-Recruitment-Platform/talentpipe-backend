package com.talentpipe.interview.repository;

import com.talentpipe.interview.entity.InterviewPanelMember;
import com.talentpipe.interview.entity.InterviewStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** People booked onto each interview (V36). */
public interface InterviewPanelMemberRepository
        extends JpaRepository<InterviewPanelMember, InterviewPanelMember.Key> {

    List<InterviewPanelMember> findAllByInterviewIdOrderByAddedAtAscUserIdAsc(UUID interviewId);

    List<InterviewPanelMember> findAllByInterviewIdInOrderByAddedAtAscUserIdAsc(Collection<UUID> interviewIds);

    List<InterviewPanelMember> findAllByUserIdAndTenantIdOrderByAddedAtAsc(UUID userId, UUID tenantId);

    boolean existsByInterviewIdAndUserId(UUID interviewId, UUID userId);

    void deleteAllByInterviewId(UUID interviewId);

    /**
     * Interviews where any of {@code userIds} is already booked at an overlapping
     * time. Cancelled interviews free the time; the caller ignores the interview
     * being rescheduled.
     */
    @Query("""
            select distinct m.interviewId from InterviewPanelMember m, Interview i
            where m.interviewId = i.id
              and m.tenantId = :tenantId
              and i.tenantId = :tenantId
              and m.userId in :userIds
              and i.status <> :cancelled
              and i.startAt < :endAt
              and i.endAt > :startAt
            """)
    List<UUID> findConflictingInterviewIds(@Param("userIds") Collection<UUID> userIds,
                                           @Param("tenantId") UUID tenantId,
                                           @Param("startAt") Instant startAt,
                                           @Param("endAt") Instant endAt,
                                           @Param("cancelled") InterviewStatus cancelled);
}

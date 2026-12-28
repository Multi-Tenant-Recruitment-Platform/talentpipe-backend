package com.talentpipe.notification.inapp.repository;

import com.talentpipe.notification.inapp.entity.InAppNotification;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InAppNotificationRepository extends JpaRepository<InAppNotification, UUID> {

    /** The interview moved or was cancelled, so nobody owes feedback on it yet. */
    @Modifying
    @Query("""
            delete from InAppNotification n
            where n.tenantId = :tenantId and n.interviewId = :interviewId
              and n.type = com.talentpipe.notification.inapp.entity.InAppNotificationType.FEEDBACK_OWED
            """)
    int deleteFeedbackOwed(@Param("tenantId") UUID tenantId, @Param("interviewId") UUID interviewId);

    /** The interviewer has given the feedback they were asked for. */
    @Modifying
    @Query("""
            update InAppNotification n set n.readAt = :at
            where n.tenantId = :tenantId and n.interviewId = :interviewId and n.recipientUserId = :userId
              and n.readAt is null
              and n.type = com.talentpipe.notification.inapp.entity.InAppNotificationType.FEEDBACK_OWED
            """)
    int markFeedbackOwedRead(@Param("tenantId") UUID tenantId, @Param("interviewId") UUID interviewId,
                             @Param("userId") UUID userId, @Param("at") Instant at);
}

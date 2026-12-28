package com.talentpipe.notification.inapp.entity;

import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.common.tenant.TenantFilters;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.UuidGenerator;

/**
 * One thing one person is told about (V38). Holds ids only: whoever reads the
 * list decides what may be shown, at that moment.
 *
 * <p>Marking as read is a bulk update in the service, so there is no setter
 * for it here.</p>
 */
@Entity
@Table(name = "in_app_notifications")
@Filter(name = TenantFilters.TENANT_FILTER, condition = "tenant_id = :tenantId")
public class InAppNotification {

    @Id
    @UuidGenerator
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "recipient_user_id", updatable = false)
    private UUID recipientUserId;

    @Column(name = "recipient_candidate_id", updatable = false)
    private UUID recipientCandidateId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, updatable = false, length = 40)
    private InAppNotificationType type;

    @Column(name = "application_id", nullable = false, updatable = false)
    private UUID applicationId;

    @Column(name = "interview_id", updatable = false)
    private UUID interviewId;

    @Enumerated(EnumType.STRING)
    @Column(name = "application_status", updatable = false, length = 20)
    private ApplicationStatus applicationStatus;

    @Column(name = "read_at")
    private Instant readAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected InAppNotification() {
        // for JPA
    }

    private InAppNotification(UUID tenantId, InAppNotificationType type, UUID applicationId, UUID interviewId,
                              Instant at) {
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
        this.type = Objects.requireNonNull(type, "type");
        this.applicationId = Objects.requireNonNull(applicationId, "applicationId");
        this.interviewId = interviewId;
        this.createdAt = Objects.requireNonNull(at, "at");
    }

    /** @param interviewId the interview it is about; null when it is about the application */
    public static InAppNotification forMember(UUID tenantId, UUID userId, InAppNotificationType type,
                                              UUID applicationId, UUID interviewId, Instant at) {
        InAppNotification notification = new InAppNotification(tenantId, type, applicationId, interviewId, at);
        notification.recipientUserId = Objects.requireNonNull(userId, "userId");
        return notification;
    }

    public static InAppNotification forCandidate(UUID tenantId, UUID candidateId, InAppNotificationType type,
                                                 UUID applicationId, UUID interviewId, Instant at) {
        InAppNotification notification = new InAppNotification(tenantId, type, applicationId, interviewId, at);
        notification.recipientCandidateId = Objects.requireNonNull(candidateId, "candidateId");
        return notification;
    }

    /** Tells a candidate their application now reads {@code status}. */
    public static InAppNotification statusChanged(UUID tenantId, UUID candidateId, UUID applicationId,
                                                  ApplicationStatus status, Instant at) {
        InAppNotification notification = forCandidate(tenantId, candidateId,
                InAppNotificationType.APPLICATION_STATUS_CHANGED, applicationId, null, at);
        notification.applicationStatus = Objects.requireNonNull(status, "status");
        return notification;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getRecipientUserId() { return recipientUserId; }
    public UUID getRecipientCandidateId() { return recipientCandidateId; }
    public InAppNotificationType getType() { return type; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getInterviewId() { return interviewId; }
    public ApplicationStatus getApplicationStatus() { return applicationStatus; }
    public Instant getReadAt() { return readAt; }
    public Instant getCreatedAt() { return createdAt; }
}

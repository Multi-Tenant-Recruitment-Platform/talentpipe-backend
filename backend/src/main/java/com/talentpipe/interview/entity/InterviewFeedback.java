package com.talentpipe.interview.entity;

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
 * One panel member's submitted feedback for one interview (V37). Written once,
 * never edited.
 */
@Entity
@Table(name = "interview_feedback")
@Filter(name = TenantFilters.TENANT_FILTER, condition = "tenant_id = :tenantId")
public class InterviewFeedback {

    @Id
    @UuidGenerator
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "interview_id", nullable = false, updatable = false)
    private UUID interviewId;

    @Column(name = "interviewer_user_id", nullable = false, updatable = false)
    private UUID interviewerUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "recommendation", nullable = false, updatable = false, length = 20)
    private InterviewRecommendation recommendation;

    @Column(name = "notes", updatable = false, length = 4000)
    private String notes;

    @Column(name = "submitted_at", nullable = false, updatable = false)
    private Instant submittedAt;

    protected InterviewFeedback() {
        // for JPA
    }

    public InterviewFeedback(UUID tenantId, UUID interviewId, UUID interviewerUserId,
                             InterviewRecommendation recommendation, String notes, Instant at) {
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
        this.interviewId = Objects.requireNonNull(interviewId, "interviewId");
        this.interviewerUserId = Objects.requireNonNull(interviewerUserId, "interviewerUserId");
        this.recommendation = Objects.requireNonNull(recommendation, "recommendation");
        this.notes = notes;
        this.submittedAt = Objects.requireNonNull(at, "at");
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getInterviewId() { return interviewId; }
    public UUID getInterviewerUserId() { return interviewerUserId; }
    public InterviewRecommendation getRecommendation() { return recommendation; }
    public String getNotes() { return notes; }
    public Instant getSubmittedAt() { return submittedAt; }
}

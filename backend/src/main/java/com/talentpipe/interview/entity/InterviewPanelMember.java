package com.talentpipe.interview.entity;

import com.talentpipe.common.tenant.TenantFilters;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Filter;

/**
 * One interviewer chosen for a particular interview booking (V36).
 *
 * <p>Distinct from the vacancy's round panel ({@code job_stage_interviewers}):
 * that says who may interview in a round, this says who is actually booked for
 * this candidate's interview.</p>
 */
@Entity
@Table(name = "interview_panel_members")
@Filter(name = TenantFilters.TENANT_FILTER, condition = "tenant_id = :tenantId")
@IdClass(InterviewPanelMember.Key.class)
public class InterviewPanelMember {

    @Id
    @Column(name = "interview_id", nullable = false, updatable = false)
    private UUID interviewId;

    @Id
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @CreationTimestamp
    @Column(name = "added_at", nullable = false, updatable = false)
    private Instant addedAt;

    protected InterviewPanelMember() {
        // for JPA
    }

    public InterviewPanelMember(UUID interviewId, UUID userId, UUID tenantId) {
        this.interviewId = Objects.requireNonNull(interviewId, "interviewId");
        this.userId = Objects.requireNonNull(userId, "userId");
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
    }

    public UUID getInterviewId() { return interviewId; }
    public UUID getUserId() { return userId; }
    public UUID getTenantId() { return tenantId; }
    public Instant getAddedAt() { return addedAt; }

    /** Composite primary key: one row per person per interview. */
    public static class Key implements Serializable {

        private UUID interviewId;
        private UUID userId;

        protected Key() {
            // for JPA
        }

        public Key(UUID interviewId, UUID userId) {
            this.interviewId = interviewId;
            this.userId = userId;
        }

        @Override
        public boolean equals(Object other) {
            return this == other
                    || (other instanceof Key key
                        && Objects.equals(interviewId, key.interviewId)
                        && Objects.equals(userId, key.userId));
        }

        @Override
        public int hashCode() {
            return Objects.hash(interviewId, userId);
        }
    }
}

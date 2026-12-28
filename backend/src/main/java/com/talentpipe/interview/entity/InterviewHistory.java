package com.talentpipe.interview.entity;

import com.talentpipe.common.tenant.TenantFilters;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

/**
 * One recorded change to an interview booking (V36): scheduled, rescheduled
 * or cancelled, with the before/after snapshots. Append-only.
 */
@Entity
@Table(name = "interview_history")
@Filter(name = TenantFilters.TENANT_FILTER, condition = "tenant_id = :tenantId")
public class InterviewHistory {

    @Id
    @UuidGenerator
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "interview_id", nullable = false, updatable = false)
    private UUID interviewId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, updatable = false, length = 20)
    private InterviewAction action;

    @Column(name = "actor_user_id", updatable = false)
    private UUID actorUserId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "previous_state", nullable = false, updatable = false, columnDefinition = "jsonb")
    private Map<String, Object> previousState = new LinkedHashMap<>();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "new_state", nullable = false, updatable = false, columnDefinition = "jsonb")
    private Map<String, Object> newState = new LinkedHashMap<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected InterviewHistory() {
        // for JPA
    }

    public InterviewHistory(UUID tenantId, UUID interviewId, InterviewAction action, UUID actorUserId,
                            Map<String, Object> previousState, Map<String, Object> newState, Instant at) {
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
        this.interviewId = Objects.requireNonNull(interviewId, "interviewId");
        this.action = Objects.requireNonNull(action, "action");
        this.actorUserId = actorUserId;
        this.previousState = previousState == null ? new LinkedHashMap<>() : new LinkedHashMap<>(previousState);
        this.newState = newState == null ? new LinkedHashMap<>() : new LinkedHashMap<>(newState);
        this.createdAt = Objects.requireNonNull(at, "at");
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public UUID getInterviewId() { return interviewId; }
    public InterviewAction getAction() { return action; }
    public UUID getActorUserId() { return actorUserId; }
    public Map<String, Object> getPreviousState() { return Collections.unmodifiableMap(previousState); }
    public Map<String, Object> getNewState() { return Collections.unmodifiableMap(newState); }
    public Instant getCreatedAt() { return createdAt; }
}

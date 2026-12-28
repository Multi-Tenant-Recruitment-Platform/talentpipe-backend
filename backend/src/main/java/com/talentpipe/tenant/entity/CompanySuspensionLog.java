package com.talentpipe.tenant.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

/**
 * Append-only record of a platform administrator suspending or reactivating a
 * company (V43). Stores the actor and the required reason.
 */
@Entity
@Table(name = "company_suspension_log")
public class CompanySuspensionLog {

    @Id
    @UuidGenerator
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, updatable = false, length = 20)
    private SuspensionAction action;

    @Column(name = "reason", nullable = false, updatable = false, length = 500)
    private String reason;

    @Column(name = "actor_user_id", updatable = false)
    private UUID actorUserId;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    protected CompanySuspensionLog() {
        // for JPA
    }

    public CompanySuspensionLog(UUID tenantId, SuspensionAction action, String reason, UUID actorUserId,
                                Instant occurredAt) {
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
        this.action = Objects.requireNonNull(action, "action");
        this.reason = Objects.requireNonNull(reason, "reason");
        this.actorUserId = actorUserId;
        this.occurredAt = Objects.requireNonNull(occurredAt, "occurredAt");
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public SuspensionAction getAction() { return action; }
    public String getReason() { return reason; }
    public UUID getActorUserId() { return actorUserId; }
    public Instant getOccurredAt() { return occurredAt; }
}

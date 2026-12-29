package com.talentpipe.job.entity;

import com.talentpipe.common.tenant.TenantFilters;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import jakarta.persistence.Version;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.UuidGenerator;

/**
 * The scorecard of one interview round of a vacancy (V32): the round's
 * interviewers rate each candidate on its {@link InterviewScorecardCriterion}
 * rows, each out of {@value #MAX_SCORE}.
 *
 * <p>Lives beside {@link JobStage}, like {@link JobStagePanel}: the stage is a
 * copy written once, the scorecard changes while the vacancy is worked on. The
 * database keeps a scorecard on an interview stage of the same vacancy and
 * company (composite foreign key, V32).</p>
 */
@Entity
@Table(name = "interview_scorecards")
// Tenant-scoped: joins the ORM tenant filter defined on User (see TenantFilterAspect).
@Filter(name = TenantFilters.TENANT_FILTER, condition = "tenant_id = :tenantId")
public class InterviewScorecard {

    /** Every criterion is scored out of this. */
    public static final int MAX_SCORE = 10;

    /** The fewest and the most criteria a scorecard may have. */
    public static final int MIN_CRITERIA = 1;
    public static final int MAX_CRITERIA = 20;

    /** The only stage type a scorecard may hang off; stored so the V32 foreign key can check it. */
    private static final String INTERVIEW = "INTERVIEW";

    @Id
    @UuidGenerator
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "job_id", nullable = false, updatable = false)
    private UUID jobId;

    @Column(name = "job_stage_id", nullable = false, updatable = false)
    private UUID jobStageId;

    @Column(name = "stage_type", nullable = false, updatable = false, length = 30)
    private String stageType = INTERVIEW;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Set on every save, because a save that only changes the criteria changes nothing on this row. */
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private int version;

    protected InterviewScorecard() {
        // for JPA
    }

    public InterviewScorecard(JobStage round, UUID createdBy, Instant at) {
        Objects.requireNonNull(round, "round");
        this.tenantId = round.getTenantId();
        this.jobId = round.getJobId();
        this.jobStageId = round.getId();
        this.createdBy = createdBy;
        this.updatedBy = createdBy;
        this.updatedAt = Objects.requireNonNull(at, "at");
    }

    /** Records who last changed the scorecard, and when. */
    public void revisedBy(UUID userId, Instant at) {
        this.updatedBy = userId;
        this.updatedAt = Objects.requireNonNull(at, "at");
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getJobId() {
        return jobId;
    }

    public UUID getJobStageId() {
        return jobStageId;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public UUID getUpdatedBy() {
        return updatedBy;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public int getVersion() {
        return version;
    }
}

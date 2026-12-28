package com.talentpipe.interview.entity;

import com.talentpipe.common.entity.BaseEntity;
import com.talentpipe.common.tenant.TenantFilters;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * A scheduled interview for a candidate in one interview round (V36).
 *
 * <p>The start and end instants are stored in UTC; {@code timeZone} keeps the
 * zone the organiser entered them in so the booking reads back correctly in
 * another time zone. Rescheduling and cancelling are state changes recorded in
 * {@link InterviewHistory} by the service, in the same transaction.</p>
 */
@Entity
@Table(name = "interviews")
@Filter(name = TenantFilters.TENANT_FILTER, condition = "tenant_id = :tenantId")
public class Interview extends BaseEntity {

    private static final String INTERVIEW = "INTERVIEW";

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private UUID applicationId;

    @Column(name = "job_id", nullable = false, updatable = false)
    private UUID jobId;

    @Column(name = "job_stage_id", nullable = false, updatable = false)
    private UUID jobStageId;

    @Column(name = "stage_type", nullable = false, updatable = false, length = 30)
    private String stageType = INTERVIEW;

    @Column(name = "start_at", nullable = false)
    private Instant startAt;

    @Column(name = "end_at", nullable = false)
    private Instant endAt;

    @Column(name = "time_zone", nullable = false, length = 64)
    private String timeZone;

    @Enumerated(EnumType.STRING)
    @Column(name = "location_type", nullable = false, length = 20)
    private InterviewLocationType locationType;

    @Column(name = "location", nullable = false, length = 500)
    private String location;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private InterviewStatus status = InterviewStatus.SCHEDULED;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @Column(name = "cancelled_by")
    private UUID cancelledBy;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "result_average", precision = 5, scale = 2)
    private BigDecimal resultAverage;

    @Enumerated(EnumType.STRING)
    @Column(name = "result_outcome", length = 20)
    private InterviewResultOutcome resultOutcome;

    @Column(name = "result_recorded_at")
    private Instant resultRecordedAt;

    protected Interview() {
        // for JPA
    }

    public Interview(UUID tenantId, UUID applicationId, UUID jobId, UUID jobStageId,
                     Instant startAt, Instant endAt, String timeZone,
                     InterviewLocationType locationType, String location, UUID createdBy) {
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
        this.applicationId = Objects.requireNonNull(applicationId, "applicationId");
        this.jobId = Objects.requireNonNull(jobId, "jobId");
        this.jobStageId = Objects.requireNonNull(jobStageId, "jobStageId");
        setSchedule(startAt, endAt, timeZone, locationType, location);
        this.createdBy = createdBy;
    }

    /** Changes the agreed date/time/time zone/place and marks the booking rescheduled. */
    public void reschedule(Instant startAt, Instant endAt, String timeZone,
                           InterviewLocationType locationType, String location) {
        if (status == InterviewStatus.CANCELLED) {
            throw new IllegalStateException("A cancelled interview cannot be rescheduled");
        }
        setSchedule(startAt, endAt, timeZone, locationType, location);
        this.status = InterviewStatus.RESCHEDULED;
    }

    /** Cancels the booking. Calling it on an already cancelled booking changes nothing. */
    public void cancel(UUID actorUserId, Instant at) {
        if (status == InterviewStatus.CANCELLED) {
            return;
        }
        this.status = InterviewStatus.CANCELLED;
        this.cancelledBy = actorUserId;
        this.cancelledAt = Objects.requireNonNull(at, "at");
    }

    /** Records the final averaged result once every panel member has answered. */
    public void recordResult(BigDecimal averageOutOf100, InterviewResultOutcome outcome, Instant at) {
        this.resultAverage = Objects.requireNonNull(averageOutOf100, "averageOutOf100");
        this.resultOutcome = Objects.requireNonNull(outcome, "outcome");
        this.resultRecordedAt = Objects.requireNonNull(at, "at");
    }

    public boolean hasResult() {
        return resultRecordedAt != null;
    }

    private void setSchedule(Instant startAt, Instant endAt, String timeZone,
                             InterviewLocationType locationType, String location) {
        if (startAt == null || endAt == null || !endAt.isAfter(startAt)) {
            throw new IllegalArgumentException("The interview must end after it starts");
        }
        this.startAt = startAt;
        this.endAt = endAt;
        this.timeZone = Objects.requireNonNull(timeZone, "timeZone");
        this.locationType = Objects.requireNonNull(locationType, "locationType");
        this.location = Objects.requireNonNull(location, "location");
    }

    public UUID getTenantId() { return tenantId; }
    public UUID getApplicationId() { return applicationId; }
    public UUID getJobId() { return jobId; }
    public UUID getJobStageId() { return jobStageId; }
    public Instant getStartAt() { return startAt; }
    public Instant getEndAt() { return endAt; }
    public String getTimeZone() { return timeZone; }
    public InterviewLocationType getLocationType() { return locationType; }
    public String getLocation() { return location; }
    public InterviewStatus getStatus() { return status; }
    public UUID getCreatedBy() { return createdBy; }
    public UUID getCancelledBy() { return cancelledBy; }
    public Instant getCancelledAt() { return cancelledAt; }
    public long getVersion() { return version; }
    public BigDecimal getResultAverage() { return resultAverage; }
    public InterviewResultOutcome getResultOutcome() { return resultOutcome; }
    public Instant getResultRecordedAt() { return resultRecordedAt; }
}

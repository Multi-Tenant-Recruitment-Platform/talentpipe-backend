package com.talentpipe.job.entity;

import com.talentpipe.common.tenant.TenantFilters;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.UuidGenerator;

/**
 * One thing an interview round's interviewers rate, out of
 * {@value InterviewScorecard#MAX_SCORE} (V32).
 *
 * <p>A scorecard is saved whole: its criteria are replaced together, never
 * edited one by one, so a row is written once and never changed.</p>
 */
@Entity
@Table(name = "interview_scorecard_criteria")
@Immutable
// Tenant-scoped: joins the ORM tenant filter defined on User (see TenantFilterAspect).
@Filter(name = TenantFilters.TENANT_FILTER, condition = "tenant_id = :tenantId")
public class InterviewScorecardCriterion {

    @Id
    @UuidGenerator
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "scorecard_id", nullable = false, updatable = false)
    private UUID scorecardId;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "position", nullable = false, updatable = false)
    private int position;

    @Column(name = "name", nullable = false, updatable = false, length = 80)
    private String name;

    @Column(name = "guidance", updatable = false, length = 300)
    private String guidance;

    @Column(name = "max_score", nullable = false, updatable = false)
    private int maxScore = InterviewScorecard.MAX_SCORE;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected InterviewScorecardCriterion() {
        // for JPA
    }

    public InterviewScorecardCriterion(InterviewScorecard scorecard, int position, String name, String guidance) {
        Objects.requireNonNull(scorecard, "scorecard");
        this.scorecardId = Objects.requireNonNull(scorecard.getId(), "scorecard id");
        this.tenantId = scorecard.getTenantId();
        this.position = position;
        this.name = Objects.requireNonNull(name, "name");
        this.guidance = guidance;
    }

    public UUID getId() {
        return id;
    }

    public UUID getScorecardId() {
        return scorecardId;
    }

    public int getPosition() {
        return position;
    }

    public String getName() {
        return name;
    }

    public String getGuidance() {
        return guidance;
    }

    public int getMaxScore() {
        return maxScore;
    }
}

package com.talentpipe.interview.entity;

import com.talentpipe.common.tenant.TenantFilters;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.UuidGenerator;

/**
 * One criterion score inside a submitted {@link InterviewFeedback} (V37).
 * The criterion name/position are snapshotted so later scorecard edits cannot
 * rewrite history.
 */
@Entity
@Table(name = "interview_feedback_scores")
@Filter(name = TenantFilters.TENANT_FILTER, condition = "tenant_id = :tenantId")
public class InterviewFeedbackScore {

    @Id
    @UuidGenerator
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "feedback_id", nullable = false, updatable = false)
    private UUID feedbackId;

    @Column(name = "criterion_id", updatable = false)
    private UUID criterionId;

    @Column(name = "criterion_name", nullable = false, updatable = false, length = 80)
    private String criterionName;

    @Column(name = "position", nullable = false, updatable = false)
    private int position;

    @Column(name = "score", nullable = false, updatable = false)
    private int score;

    protected InterviewFeedbackScore() {
        // for JPA
    }

    public InterviewFeedbackScore(UUID tenantId, UUID feedbackId, UUID criterionId,
                                  String criterionName, int position, int score) {
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
        this.feedbackId = Objects.requireNonNull(feedbackId, "feedbackId");
        this.criterionId = criterionId;
        this.criterionName = Objects.requireNonNull(criterionName, "criterionName");
        this.position = position;
        this.score = score;
    }

    public UUID getId() { return id; }
    public UUID getFeedbackId() { return feedbackId; }
    public UUID getCriterionId() { return criterionId; }
    public String getCriterionName() { return criterionName; }
    public int getPosition() { return position; }
    public int getScore() { return score; }
}

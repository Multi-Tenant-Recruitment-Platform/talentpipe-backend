package com.talentpipe.candidate.entity;

import com.talentpipe.ai.StructuredCvFields;
import com.talentpipe.ai.StructuredCvFields.EducationItem;
import com.talentpipe.ai.StructuredCvFields.ExperienceItem;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Structured factual fields extracted from one versioned {@link CandidateCv} and optionally
 * corrected by the candidate. Candidate edits take precedence over later AI extraction runs.
 */
@Entity
@Table(name = "candidate_cv_details")
public class CandidateCvDetails {

    @Id
    @Column(name = "cv_id", nullable = false, updatable = false)
    private UUID cvId;

    @Column(name = "candidate_id", nullable = false, updatable = false)
    private UUID candidateId;

    @Enumerated(EnumType.STRING)
    @Column(name = "details_status", nullable = false, length = 20)
    private CvDetailsStatus detailsStatus = CvDetailsStatus.PENDING;

    @Column(name = "edited_by_candidate", nullable = false)
    private boolean editedByCandidate;

    @Column(name = "full_name", length = 200)
    private String fullName;

    @Column(name = "email", length = 255)
    private String email;

    @Column(name = "phone", length = 50)
    private String phone;

    @Column(name = "location", length = 255)
    private String location;

    @Column(name = "summary", columnDefinition = "TEXT")
    private String summary;

    @Column(name = "experience_years")
    private Integer experienceYears;

    // Stored as String[] (still serialized as a JSON array in jsonb) to avoid Hibernate 6.6's
    // List<String> type-cache collision between SqlTypes.JSON and JobVacancy's SqlTypes.ARRAY.
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "skills", nullable = false, columnDefinition = "jsonb")
    private String[] skills = new String[0];

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "experience", nullable = false, columnDefinition = "jsonb")
    private List<ExperienceItem> experience = new ArrayList<>();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "education", nullable = false, columnDefinition = "jsonb")
    private List<EducationItem> education = new ArrayList<>();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "certifications", nullable = false, columnDefinition = "jsonb")
    private String[] certifications = new String[0];

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "languages", nullable = false, columnDefinition = "jsonb")
    private String[] languages = new String[0];

    @Column(name = "model_version", length = 80)
    private String modelVersion;

    @Column(name = "extracted_at")
    private Instant extractedAt;

    @Column(name = "candidate_edited_at")
    private Instant candidateEditedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CandidateCvDetails() {
        // for JPA
    }

    public static CandidateCvDetails pending(UUID cvId, UUID candidateId) {
        CandidateCvDetails details = new CandidateCvDetails();
        details.cvId = Objects.requireNonNull(cvId, "cvId");
        details.candidateId = Objects.requireNonNull(candidateId, "candidateId");
        details.detailsStatus = CvDetailsStatus.PENDING;
        return details;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    /** Stores AI-extracted fields only while untouched by the candidate and still pending. */
    public void recordExtracted(StructuredCvFields fields, String modelVersion, Instant at) {
        if (editedByCandidate || detailsStatus != CvDetailsStatus.PENDING) {
            return;
        }
        copyFieldsFrom(fields);
        this.detailsStatus = CvDetailsStatus.EXTRACTED;
        this.modelVersion = modelVersion;
        this.extractedAt = at;
    }

    /** Records an unreadable or scanned terminal status without invoking the LLM. */
    public void recordTerminalStatus(CvDetailsStatus status, Instant at) {
        if (editedByCandidate || detailsStatus != CvDetailsStatus.PENDING) {
            return;
        }
        this.detailsStatus = status;
        this.extractedAt = status == CvDetailsStatus.EMPTY_OR_SCANNED ? at : null;
    }

    /** Copies unedited extracted details from an identical CV file. */
    public void copyExtractedFrom(CandidateCvDetails source) {
        if (editedByCandidate || detailsStatus != CvDetailsStatus.PENDING) {
            return;
        }
        if (source.editedByCandidate || source.detailsStatus != CvDetailsStatus.EXTRACTED) {
            throw new IllegalArgumentException("Source CV details are not reusable AI output");
        }
        copyFieldsFrom(source.toStructuredFields());
        this.detailsStatus = CvDetailsStatus.EXTRACTED;
        this.modelVersion = source.modelVersion;
        this.extractedAt = source.extractedAt;
    }

    /** Applies candidate corrections; blocks future background extraction from overwriting them. */
    public void applyCandidateEdits(StructuredCvFields fields, Instant at) {
        copyFieldsFrom(fields);
        this.editedByCandidate = true;
        this.candidateEditedAt = at;
    }

    public StructuredCvFields toStructuredFields() {
        return new StructuredCvFields(
                fullName, email, phone, location, summary, experienceYears,
                Arrays.asList(skills), experience, education,
                Arrays.asList(certifications), Arrays.asList(languages));
    }

    public UUID getCvId() { return cvId; }
    public UUID getCandidateId() { return candidateId; }
    public CvDetailsStatus getDetailsStatus() { return detailsStatus; }
    public boolean isEditedByCandidate() { return editedByCandidate; }
    public String getModelVersion() { return modelVersion; }
    public Instant getExtractedAt() { return extractedAt; }
    public Instant getCandidateEditedAt() { return candidateEditedAt; }
    public long getVersion() { return version; }

    @Override
    public boolean equals(Object other) {
        return this == other
                || (other instanceof CandidateCvDetails that
                && cvId != null
                && cvId.equals(that.cvId));
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }

    @Override
    public String toString() {
        return "CandidateCvDetails[cvId=" + cvId
                + ", status=" + detailsStatus
                + ", editedByCandidate=" + editedByCandidate + "]";
    }

    private void copyFieldsFrom(StructuredCvFields fields) {
        this.fullName = fields.fullName();
        this.email = fields.email();
        this.phone = fields.phone();
        this.location = fields.location();
        this.summary = fields.summary();
        this.experienceYears = fields.experienceYears();
        this.skills = fields.skills().toArray(String[]::new);
        this.experience = new ArrayList<>(fields.experience());
        this.education = new ArrayList<>(fields.education());
        this.certifications = fields.certifications().toArray(String[]::new);
        this.languages = fields.languages().toArray(String[]::new);
    }
}

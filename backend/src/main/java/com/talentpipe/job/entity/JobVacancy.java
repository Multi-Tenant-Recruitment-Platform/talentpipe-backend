package com.talentpipe.job.entity;

import com.talentpipe.common.entity.BaseEntity;
import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.tenant.TenantFilters;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import com.talentpipe.job.validator.JobVacancyPublishValidator;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A job vacancy: one advert, owned by one tenant, moving through the
 * lifecycle in {@link VacancyStatus}.
 *
 * <p>This class is the state machine. It has no setters — its state changes
 * only through {@link #applyContent}, {@link #publish}, {@link #close} and
 * {@link #archive}, and each of those refuses a move the current state does
 * not allow. Two invariants therefore hold for every instance, whichever
 * service method (or future caller) reached it:</p>
 * <ol>
 *   <li>status only ever follows the arrows in {@link VacancyStatus};</li>
 *   <li>a PUBLISHED vacancy is always complete ({@link JobVacancyPublishValidator}),
 *       because both ways of becoming or staying published check it.</li>
 * </ol>
 *
 * <p>Refusals are {@link BusinessRuleException}s (422) whose message is a
 * sentence for the recruiter: the frontend shows it word for word and treats a
 * refused move as "my screen is stale".</p>
 *
 * <p>Tenancy: {@code tenantId} is a plain UUID, not a {@code @ManyToOne
 * Tenant} — the Tenant entity belongs to the tenant module and entities never
 * cross module boundaries. The same goes for the two user ids.</p>
 *
 * <p>Concurrency: {@code version} is a JPA optimistic lock. Two recruiters
 * saving the same vacancy is a real case in a shared workspace; the second
 * save fails rather than silently overwriting the first.</p>
 *
 * <p>Not mapped here: the {@code search_vector} column. PostgreSQL generates it
 * from the content columns (see V12) and only the public search query reads it.</p>
 */
@Entity
@Table(name = "job_vacancies")
// Tenant-scoped: vacancies joins the ORM tenant filter defined on User, so a
// query made while a company is in context only ever sees that company's
// rows (see TenantFilterAspect).
@Filter(name = TenantFilters.TENANT_FILTER, condition = "tenant_id = :tenantId")
@SuppressWarnings("java:S2160") // Entity identity is defined solely by persistent ID in BaseEntity
public class JobVacancy extends BaseEntity {

    public static final String TEMPLATE_CHANGE_REFUSED =
            "The pipeline template cannot be changed after a job is created.";
    public static final String NO_PIPELINE =
            "This vacancy has no pipeline, so its screening settings cannot be changed.";

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    /** Who filed it; {@code null} for vacancies created before this was recorded. */
    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    /** Optimistic-lock counter; starts at 0 and is bumped by every stored change. */
    @Version
    @Column(name = "version", nullable = false)
    private int version;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private VacancyStatus status = VacancyStatus.DRAFT;

    // ------------------------------------------------------ basic information

    @Column(name = "title", nullable = false, length = VacancyContent.MAX_TITLE_LENGTH)
    private String title = "";

    @Column(name = "department", nullable = false, length = 120)
    private String department = "";

    /**
     * One of the company's industries, as a canonical label. Not part of
     * {@link VacancyContent}: whether a value is allowed depends on the
     * company's profile, so the service decides it ({@code VacancyIndustryPolicy}).
     */
    @Column(name = "industry", length = 100)
    private String industry;

    @Column(name = "openings", nullable = false)
    private int openings = 1;

    @Enumerated(EnumType.STRING)
    @Column(name = "employment_type", length = 20)
    private EmploymentType employmentType;

    @Enumerated(EnumType.STRING)
    @Column(name = "workplace_type", length = 20)
    private WorkplaceType workplaceType;

    @Column(name = "location", nullable = false, length = 120)
    private String location = "";

    /** A calendar day: applications are accepted through the end of it, tenant time. */
    @Column(name = "application_deadline")
    private LocalDate applicationDeadline;

    // -------------------------------------------------------- job description

    @Column(name = "job_summary", nullable = false, length = 300)
    private String jobSummary = "";

    @Column(name = "job_description", nullable = false, columnDefinition = "TEXT")
    private String jobDescription = "";

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "key_responsibilities", nullable = false, columnDefinition = "TEXT[]")
    private List<String> keyResponsibilities = new ArrayList<>();

    // -------------------------------------------------- candidate requirements

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "required_skills", nullable = false, columnDefinition = "TEXT[]")
    private List<String> requiredSkills = new ArrayList<>();

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "preferred_skills", nullable = false, columnDefinition = "TEXT[]")
    private List<String> preferredSkills = new ArrayList<>();

    /** Tools, technologies and platforms the role uses (V27). */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "tools_and_technologies", nullable = false, columnDefinition = "TEXT[]")
    private List<String> toolsAndTechnologies = new ArrayList<>();

    @Column(name = "minimum_experience_years")
    private Integer minimumExperienceYears;

    @Column(name = "education", length = 120)
    private String education;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "certifications", nullable = false, columnDefinition = "TEXT[]")
    private List<String> certifications = new ArrayList<>();

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "language_requirements", nullable = false, columnDefinition = "TEXT[]")
    private List<String> languageRequirements = new ArrayList<>();

    @Column(name = "other_requirements", length = 1000)
    private String otherRequirements;

    // ------------------------------------------------------ salary & benefits

    @Column(name = "salary_min", precision = 14, scale = 2)
    private BigDecimal salaryMin;

    @Column(name = "salary_max", precision = 14, scale = 2)
    private BigDecimal salaryMax;

    @Column(name = "currency", length = 64)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "pay_period", length = 20)
    private PayPeriod payPeriod;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "benefits", nullable = false, columnDefinition = "TEXT[]")
    private List<String> benefits = new ArrayList<>();

    // ---------------------------------------------------------- work schedule

    /** {@link WeekDay} names, Monday first. Stored as text so the column stays a plain TEXT[]. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "working_days", nullable = false, columnDefinition = "TEXT[]")
    private List<String> workingDays = new ArrayList<>();

    @Column(name = "working_hours", length = 60)
    private String workingHours;

    @Enumerated(EnumType.STRING)
    @Column(name = "shift_type", length = 20)
    private ShiftType shiftType;

    @Column(name = "expected_hours_per_week", precision = 5, scale = 2)
    private BigDecimal expectedHoursPerWeek;

    // --------------------------------------------------- recruitment settings

    @Column(name = "assigned_recruiter_id")
    private UUID assignedRecruiterId;

    @Column(name = "hiring_manager_id")
    private UUID hiringManagerId;

    @Column(name = "recruitment_pipeline_id", length = 40)
    private String recruitmentPipelineId;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "screening_questions", nullable = false, columnDefinition = "TEXT[]")
    private List<String> screeningQuestions = new ArrayList<>();

    // ------------------------------------------------- feature switches (V20)

    /** Score incoming applications against the vacancy (PB-015). */
    @Column(name = "ai_screening_enabled", nullable = false)
    private boolean aiScreeningEnabled;

    /** Suggest people from the talent pool who fit the vacancy (PB-015). */
    @Column(name = "candidate_matching_enabled", nullable = false)
    private boolean candidateMatchingEnabled;

    // ------------------------------------------------------- pipeline (V23)

    /**
     * The template the vacancy was created from; its stages were copied to
     * {@link JobStage}. Never written after the insert: the database clears it
     * if the template is deleted, and the copied stages stay.
     * {@code null} for vacancies created before V23.
     */
    @Column(name = "pipeline_template_id", updatable = false)
    private UUID pipelineTemplateId;

    @Column(name = "auto_threshold")
    private Integer autoThreshold;

    @Column(name = "manual_threshold")
    private Integer manualThreshold;

    /** Reviewers screen applicants without seeing who they are. */
    @Column(name = "blind_mode_enabled", nullable = false)
    private boolean blindModeEnabled;

    // ---------------------------------------------- ideal candidate matching (V27)

    /**
     * Whether the vacancy's pipeline template offers ideal candidate matching,
     * copied when the vacancy is created so later template changes do not reach it.
     */
    @Column(name = "ideal_matching_available", nullable = false)
    private boolean idealMatchingAvailable;

    /** The vacancy's own switch: screen applicants against its weighted criteria. */
    @Column(name = "ideal_matching_enabled", nullable = false)
    private boolean idealMatchingEnabled;

    /** Off / Extra score / Rule (stored only this sprint; scorer deferred to next sprint). */
    @Enumerated(EnumType.STRING)
    @Column(name = "ideal_person_mode", nullable = false, length = 20)
    private IdealPersonMode idealPersonMode = IdealPersonMode.OFF;

    /** Accepted degree types when the education asked for is a degree. Not weighted. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "matching_degree_types", nullable = false, columnDefinition = "TEXT[]")
    private List<String> matchingDegreeTypes = new ArrayList<>();

    /** Certifications that count in a candidate's favour. Not weighted. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "matching_nice_to_have_certifications", nullable = false, columnDefinition = "TEXT[]")
    private List<String> matchingNiceToHaveCertifications = new ArrayList<>();

    /**
     * The template's name when the vacancy was created (V24) — kept, not read
     * live, so a renamed or deleted template does not change it.
     */
    @Column(name = "pipeline_template_name", updatable = false, length = 120)
    private String pipelineTemplateName;

    /** How many stages were copied to {@link JobStage}; stages never change, so neither does this. */
    @Column(name = "stage_count", updatable = false)
    private Integer stageCount;

    @Column(name = "interview_round_count", updatable = false)
    private Integer interviewRoundCount;

    // ---------------------------------------------------- lifecycle timestamps

    /** Set on entering each state and never cleared, so the history survives archiving. */
    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "archived_at")
    private Instant archivedAt;

    // ------------------------------------------------------------ constructors

    protected JobVacancy() {
        // for JPA
    }

    /**
     * A new vacancy, always born a DRAFT. A vacancy "created as published" is
     * a draft that is published in the same transaction — one route into
     * PUBLISHED, so one place the publish rules can be skipped: none.
     */
    public JobVacancy(UUID tenantId, UUID createdBy, VacancyContent content) {
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
        this.createdBy = createdBy;
        copyFrom(content);
    }

    /** A new vacancy whose creator is not recorded. */
    public JobVacancy(UUID tenantId, VacancyContent content) {
        this(tenantId, null, content);
    }

    // ----------------------------------------------------------------- content

    /**
     * Replaces the advert's content (PB-019). Status is never touched: every
     * status change has its own method below, with its own rule.
     *
     * @param today the current date in the tenant's timezone, used to judge
     *              the deadline when the vacancy is live
     * @throws BusinessRuleException (422) if the vacancy is closed or
     *         archived, or if it is published and the new content would leave
     *         it incomplete
     */
    public void applyContent(VacancyContent content, LocalDate today) {
        requireEditable();
        if (status == VacancyStatus.PUBLISHED) {
            JobVacancyPublishValidator.requireComplete(content, today, JobVacancyPublishValidator.MUST_STAY_COMPLETE);
        }
        copyFrom(content);
    }

    /**
     * Refuses an edit on a vacancy that is past editing. Exposed so a caller
     * can report "closed" before it reports anything less fundamental about
     * the same request (a stale version, say).
     *
     * @throws BusinessRuleException (422) if the vacancy is closed or archived
     */
    public void requireEditable() {
        if (!status.isEditable()) {
            throw new BusinessRuleException(
                    "This vacancy is " + status.description() + " and can no longer be edited.");
        }
    }

    /**
     * Files the vacancy under an industry already checked against its
     * company's ({@code VacancyIndustryPolicy}). Changes with the content, so
     * only while the vacancy is editable.
     *
     * @throws BusinessRuleException (422) if the vacancy is closed or archived
     */
    public void fileUnder(String industry) {
        requireEditable();
        this.industry = industry;
    }

    /**
     * Turns the vacancy's features on or off; a {@code null} switch keeps its
     * value. Only while the vacancy is editable: once it is closed no new
     * applications arrive to screen or match.
     *
     * @throws BusinessRuleException (422) if the vacancy is closed or archived
     */
    public void switchFeatures(Boolean aiScreening, Boolean candidateMatching) {
        requireEditable();
        if (aiScreening != null) {
            this.aiScreeningEnabled = aiScreening;
        }
        if (candidateMatching != null) {
            this.candidateMatchingEnabled = candidateMatching;
        }
    }

    /**
     * Refuses a change to who works on the vacancy once it is archived.
     * A closed vacancy can still change hands: its applicants are still being
     * interviewed and decided on.
     *
     * @throws BusinessRuleException (422) if the vacancy is archived
     */
    public void requireTeamEditable() {
        if (status == VacancyStatus.ARCHIVED) {
            throw new BusinessRuleException(
                    "This vacancy is archived, so its hiring team can no longer be changed.");
        }
    }

    /**
     * Puts a new vacancy on the pipeline it was created from, with the
     * screening settings resolved from that template. Happens once: a
     * vacancy keeps its own copy of the pipeline, so the template it came
     * from never changes afterwards.
     *
     * @throws IllegalStateException if the vacancy is already on a pipeline
     */
    public void runOn(VacancyPipeline pipeline) {
        Objects.requireNonNull(pipeline, "pipeline");
        if (this.pipelineTemplateId != null) {
            throw new IllegalStateException("Vacancy " + getId() + " is already on pipeline " + pipelineTemplateId);
        }
        this.pipelineTemplateId = pipeline.templateId();
        this.pipelineTemplateName = pipeline.templateName();
        this.autoThreshold = pipeline.autoThreshold();
        this.manualThreshold = pipeline.manualThreshold();
        this.blindModeEnabled = pipeline.blindModeEnabled();
        this.stageCount = pipeline.stageCount();
        this.interviewRoundCount = pipeline.interviewRoundCount();
    }

    /**
     * Puts a duplicate on the pipeline of the vacancy it was copied from: the
     * same template link, name, screening settings and stage counts. Taken
     * from the source's own snapshot, not from the template as it is now, so
     * the copy runs on exactly the pipeline the original does — whether the
     * template has since been edited, archived or deleted. A source created
     * before pipeline templates has no pipeline and passes none on. Its stages
     * are copied separately ({@code PipelineSnapshotService#copyStagesOf}).
     *
     * @throws IllegalStateException if this vacancy is already on a pipeline
     */
    public void runOnCopyOf(JobVacancy source) {
        Objects.requireNonNull(source, "source");
        if (isOnPipeline()) {
            throw new IllegalStateException("Vacancy " + getId() + " is already on a pipeline");
        }
        if (!source.isOnPipeline()) {
            return;
        }
        this.pipelineTemplateId = source.pipelineTemplateId;
        this.pipelineTemplateName = source.pipelineTemplateName;
        this.autoThreshold = source.autoThreshold;
        this.manualThreshold = source.manualThreshold;
        this.blindModeEnabled = source.blindModeEnabled;
        this.stageCount = source.stageCount;
        this.interviewRoundCount = source.interviewRoundCount;
        this.idealMatchingAvailable = source.idealMatchingAvailable;
    }

    /**
     * Records whether the pipeline this new vacancy runs on offers ideal
     * candidate matching. Set once, with {@link #runOn}.
     */
    public void offerIdealMatching(boolean available) {
        this.idealMatchingAvailable = available;
    }

    /**
     * Sets the ideal candidate profile's switch and its two unweighted lists.
     * The weighted criteria are stored separately ({@code JobScreeningCriteria}).
     *
     * @throws BusinessRuleException (422) the vacancy is closed or archived, or
     *         matching is switched on where its pipeline does not offer it
     */
    public void describeIdealCandidate(boolean enabled, List<String> degreeTypes,
                                       List<String> niceToHaveCertifications) {
        describeIdealCandidate(
                enabled ? IdealPersonMode.EXTRA_SCORE : IdealPersonMode.OFF,
                degreeTypes,
                niceToHaveCertifications);
    }

    /**
     * Sets the ideal candidate profile's mode and keeps {@code idealMatchingEnabled}
     * synchronized ({@code mode.isActive()}).
     *
     * @throws BusinessRuleException (422) the vacancy is closed or archived, or
     *         an active mode is requested where its pipeline does not offer it
     */
    public void describeIdealCandidate(IdealPersonMode mode, List<String> degreeTypes,
                                       List<String> niceToHaveCertifications) {
        requireEditable();
        IdealPersonMode effectiveMode = Objects.requireNonNullElse(mode, IdealPersonMode.OFF);
        if (effectiveMode.isActive() && !idealMatchingAvailable) {
            throw new BusinessRuleException(
                    "This vacancy's pipeline template does not offer ideal candidate matching.");
        }
        this.idealPersonMode = effectiveMode;
        this.idealMatchingEnabled = effectiveMode.isActive();
        this.matchingDegreeTypes = List.copyOf(degreeTypes);
        this.matchingNiceToHaveCertifications = List.copyOf(niceToHaveCertifications);
    }

    public boolean isIdealMatchingAvailable() {
        return idealMatchingAvailable;
    }

    public boolean isIdealMatchingEnabled() {
        return idealMatchingEnabled;
    }

    public IdealPersonMode getIdealPersonMode() {
        return idealPersonMode;
    }

    public List<String> getMatchingDegreeTypes() {
        return List.copyOf(matchingDegreeTypes);
    }

    public List<String> getMatchingNiceToHaveCertifications() {
        return List.copyOf(matchingNiceToHaveCertifications);
    }

    /**
     * Whether the vacancy runs on a pipeline. Judged by the thresholds, not
     * the template id: deleting a template clears {@code pipelineTemplateId}
     * (V23), yet the vacancy keeps its settings and stages. {@link #runOn}
     * always sets the thresholds and nothing clears them, so only vacancies
     * created before pipeline templates have none.
     */
    public boolean isOnPipeline() {
        return autoThreshold != null;
    }

    /** @throws BusinessRuleException (422) if the vacancy was created before pipeline templates */
    public void requireOnPipeline() {
        if (!isOnPipeline()) {
            throw new BusinessRuleException(NO_PIPELINE);
        }
    }

    /**
     * Refuses an edit that names a template other than the one the vacancy was
     * created from: the stages were copied from that template, so a different
     * one would describe a pipeline the vacancy does not run on. Leaving the
     * id out, or sending back the stored one, is fine; with no stored id (the
     * template was deleted, or the vacancy is older than templates) any id
     * sent is a change.
     *
     * @throws BusinessRuleException (422) if {@code requested} is another template
     */
    public void requireTemplateUnchanged(UUID requested) {
        if (requested != null && !requested.equals(pipelineTemplateId)) {
            throw new BusinessRuleException(TEMPLATE_CHANGE_REFUSED);
        }
    }

    /**
     * Replaces the screening settings: both thresholds and blind mode. The
     * template, its name, the stage counts and the stages stay as they were
     * copied. Every check runs before anything changes, so a refusal leaves
     * the vacancy untouched.
     *
     * @throws BusinessRuleException (422) if the vacancy is closed or archived,
     *         has no pipeline, or the thresholds break {@link ScreeningThresholds}
     */
    public void updatePipelineSettings(int auto, int manual, boolean blind) {
        requireEditable();
        requireOnPipeline();
        ScreeningThresholds.requireValid(auto, manual);
        this.autoThreshold = auto;
        this.manualThreshold = manual;
        this.blindModeEnabled = blind;
    }

    /** The advert as currently stored — the inverse of {@link #applyContent}. */
    public VacancyContent content() {
        return new VacancyContent(
                title, department, openings, employmentType, workplaceType, location, applicationDeadline,
                jobSummary, jobDescription, keyResponsibilities,
                requiredSkills, preferredSkills, toolsAndTechnologies, minimumExperienceYears, education,
                certifications, languageRequirements, otherRequirements,
                salaryMin, salaryMax, currency, payPeriod, benefits,
                workingDays.stream().map(WeekDay::valueOf).toList(),
                workingHours, shiftType, expectedHoursPerWeek,
                assignedRecruiterId, hiringManagerId, recruitmentPipelineId, screeningQuestions);
    }

    // --------------------------------------------------------------- lifecycle

    /**
     * DRAFT → PUBLISHED (PB-018): the vacancy goes onto the candidate portal.
     *
     * <p>The transition is checked before completeness, so publishing a closed
     * vacancy is refused for being closed rather than for lacking a deadline.</p>
     *
     * @param now   the moment recorded as {@code publishedAt}
     * @param today the current date in the tenant's timezone
     * @throws BusinessRuleException (422) if the vacancy is not a draft, or is
     *         a draft that is not complete enough to publish
     */
    public void publish(Instant now, LocalDate today) {
        requireTransitionTo(VacancyStatus.PUBLISHED);
        JobVacancyPublishValidator.requireComplete(content(), today, JobVacancyPublishValidator.NOT_READY_TO_PUBLISH);
        status = VacancyStatus.PUBLISHED;
        publishedAt = now;
    }

    /**
     * PUBLISHED → CLOSED (PB-020): the vacancy leaves the portal and stops
     * accepting applications. Applications already received are untouched.
     *
     * @throws BusinessRuleException (422) if the vacancy is not published
     */
    public void close(Instant now) {
        requireTransitionTo(VacancyStatus.CLOSED);
        status = VacancyStatus.CLOSED;
        closedAt = now;
    }

    /**
     * CLOSED → ARCHIVED (PB-022): the vacancy leaves the active lists. The row
     * and all three lifecycle timestamps are kept, which is what lets reports
     * still count and date it.
     *
     * @throws BusinessRuleException (422) if the vacancy is not closed
     */
    public void archive(Instant now) {
        requireTransitionTo(VacancyStatus.ARCHIVED);
        status = VacancyStatus.ARCHIVED;
        archivedAt = now;
    }

    /**
     * Whether a candidate may apply right now: the vacancy is live and its
     * deadline has not passed. The deadline day itself still counts.
     *
     * @param today the current date in the tenant's timezone
     */
    public boolean isAcceptingApplications(LocalDate today) {
        return status == VacancyStatus.PUBLISHED
                && (applicationDeadline == null || !applicationDeadline.isBefore(today));
    }

    // ----------------------------------------------------------------- getters

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public String getIndustry() {
        return industry;
    }

    public boolean isAiScreeningEnabled() {
        return aiScreeningEnabled;
    }

    public boolean isCandidateMatchingEnabled() {
        return candidateMatchingEnabled;
    }

    public UUID getPipelineTemplateId() {
        return pipelineTemplateId;
    }

    public Integer getAutoThreshold() {
        return autoThreshold;
    }

    public Integer getManualThreshold() {
        return manualThreshold;
    }

    public boolean isBlindModeEnabled() {
        return blindModeEnabled;
    }

    public String getPipelineTemplateName() {
        return pipelineTemplateName;
    }

    public Integer getStageCount() {
        return stageCount;
    }

    public Integer getInterviewRoundCount() {
        return interviewRoundCount;
    }

    public int getVersion() {
        return version;
    }

    public VacancyStatus getStatus() {
        return status;
    }

    public String getTitle() {
        return title;
    }

    public LocalDate getApplicationDeadline() {
        return applicationDeadline;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public Instant getArchivedAt() {
        return archivedAt;
    }

    /** Safe for logs: identifiers and state only, none of the advert's text. */
    @Override
    public String toString() {
        return "JobVacancy{id=" + getId() + ", tenantId=" + tenantId + ", status=" + status + "}";
    }

    // ----------------------------------------------------------------- private

    /** @throws BusinessRuleException (422) naming the rule and the state the vacancy is really in */
    private void requireTransitionTo(VacancyStatus target) {
        if (!status.canTransitionTo(target)) {
            String current = (status == target ? "already " : "") + status.description();
            throw new BusinessRuleException(target.entryRule() + " This vacancy is " + current + ".");
        }
    }

    private void copyFrom(VacancyContent content) {
        this.title = content.title();
        this.department = content.department();
        this.openings = content.openings();
        this.employmentType = content.employmentType();
        this.workplaceType = content.workplaceType();
        this.location = content.location();
        this.applicationDeadline = content.applicationDeadline();
        this.jobSummary = content.jobSummary();
        this.jobDescription = content.jobDescription();
        this.keyResponsibilities = content.keyResponsibilities();
        this.requiredSkills = content.requiredSkills();
        this.preferredSkills = content.preferredSkills();
        this.toolsAndTechnologies = content.toolsAndTechnologies();
        this.minimumExperienceYears = content.minimumExperienceYears();
        this.education = content.education();
        this.certifications = content.certifications();
        this.languageRequirements = content.languageRequirements();
        this.otherRequirements = content.otherRequirements();
        this.salaryMin = content.salaryMin();
        this.salaryMax = content.salaryMax();
        this.currency = content.currency();
        this.payPeriod = content.payPeriod();
        this.benefits = content.benefits();
        this.workingDays = content.workingDays().stream().map(WeekDay::name).toList();
        this.workingHours = content.workingHours();
        this.shiftType = content.shiftType();
        this.expectedHoursPerWeek = content.expectedHoursPerWeek();
        this.assignedRecruiterId = content.assignedRecruiterId();
        this.hiringManagerId = content.hiringManagerId();
        this.recruitmentPipelineId = content.recruitmentPipelineId();
        this.screeningQuestions = content.screeningQuestions();
    }
}

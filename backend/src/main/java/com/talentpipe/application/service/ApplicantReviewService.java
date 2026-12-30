package com.talentpipe.application.service;

import com.talentpipe.application.dto.ApplicantPage;
import com.talentpipe.application.dto.ApplicantReview;
import com.talentpipe.application.dto.HistoryOrigin;
import com.talentpipe.application.dto.OverrideDecisionRequest;
import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ApplicationStageEvent;
import com.talentpipe.application.entity.DecisionOverrideCommand;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.entity.ScreeningBands;
import com.talentpipe.application.entity.StageEventType;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.application.repository.ApplicationStageEventRepository;
import com.talentpipe.application.screening.BlindApplicationMasker;
import com.talentpipe.application.screening.BlindMode;
import com.talentpipe.auth.entity.User;
import com.talentpipe.auth.repository.UserRepository;
import com.talentpipe.candidate.dto.CandidateCvDetailsResponse;
import com.talentpipe.candidate.dto.CvWarningResponse;
import com.talentpipe.candidate.entity.Candidate;
import com.talentpipe.candidate.entity.CandidateCv;
import com.talentpipe.candidate.repository.CandidateCvRepository;
import com.talentpipe.candidate.repository.CandidateRepository;
import com.talentpipe.candidate.service.CandidateCvDetailsService;
import com.talentpipe.candidate.service.CandidateCvService;
import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.ConcurrentUpdateException;
import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.common.util.HtmlSanitizer;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.entity.JobVacancy;
import com.talentpipe.job.repository.JobStageRepository;
import com.talentpipe.job.service.JobScreeningFacade;
import com.talentpipe.job.service.VacancyAccess;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.matching.scoring.ApplicationMatchScoreRepository;
import com.talentpipe.matching.scoring.StoredApplicationScore;
import com.talentpipe.pipeline.entity.StageType;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * One application as the recruiter's applicant panel shows it, and its CV.
 *
 * <p>Access is the applicant list's: the application must belong to the
 * caller's company, and its vacancy must be one whose applicants they may see
 * ({@link VacancyAccess} with {@code applications.view.all}). Anything else
 * answers 404, like a missing application.</p>
 *
 * <p>Blind mode hides who the candidate is — name, email, phone and address —
 * using the same "Applicant #n" label as the list, until the applicant reaches
 * Onboard. Until then the original CV is refused, and the recruiter judges the
 * application by the CV's text with the identity masked.</p>
 */
@Service
public class ApplicantReviewService {

    private static final String NOT_FOUND = "Application not found";
    private static final String HIDDEN_CV_NAME = "CV";

    private final ApplicationRepository applications;
    private final VacancyAccess vacancyAccess;
    private final CandidateRepository candidates;
    private final ApplicationMatchScoreRepository matchScores;
    private final JobStageRepository stages;
    private final ApplicationStageEventRepository events;
    private final UserRepository users;
    private final CandidateCvRepository cvs;
    private final CandidateCvService cvService;
    private final CandidateCvDetailsService cvDetailsService;
    private final NamedParameterJdbcTemplate jdbc;
    private final StageScorecards scorecards;
    private final JobScreeningFacade screeningFacade;
    private final HtmlSanitizer htmlSanitizer;

    @SuppressWarnings("java:S107") // the panel draws on each of these once
    public ApplicantReviewService(ApplicationRepository applications, VacancyAccess vacancyAccess,
                                  CandidateRepository candidates, ApplicationMatchScoreRepository matchScores,
                                  JobStageRepository stages, ApplicationStageEventRepository events,
                                  UserRepository users, CandidateCvRepository cvs,
                                  CandidateCvService cvService, CandidateCvDetailsService cvDetailsService,
                                  NamedParameterJdbcTemplate jdbc, StageScorecards scorecards,
                                  JobScreeningFacade screeningFacade, HtmlSanitizer htmlSanitizer) {
        this.applications = applications;
        this.vacancyAccess = vacancyAccess;
        this.candidates = candidates;
        this.matchScores = matchScores;
        this.stages = stages;
        this.events = events;
        this.users = users;
        this.cvs = cvs;
        this.cvService = cvService;
        this.cvDetailsService = cvDetailsService;
        this.jdbc = jdbc;
        this.scorecards = scorecards;
        this.screeningFacade = screeningFacade;
        this.htmlSanitizer = htmlSanitizer;
    }

    @Transactional(readOnly = true)
    public ApplicantReview review(VacancyViewer viewer, UUID applicationId) {
        Application application = require(viewer, applicationId);
        return present(application, vacancyOf(viewer, application));
    }

    /**
     * Sends an applicant nobody has decided on yet to the vacancy's first
     * interview stage, and records who did it.
     *
     * @param version the version the recruiter was looking at
     * @throws ConcurrentUpdateException (409) when the application changed since
     * @throws BusinessRuleException     (422) unless it is new or waiting for manual review
     * @throws com.talentpipe.common.exception.ScorecardRequiredException (422 {@code SCORECARD_REQUIRED})
     *         the first interview round has no scorecard yet
     */
    @Transactional
    public ApplicantReview advanceToInterview(VacancyViewer viewer, UUID actorUserId, UUID applicationId,
                                              long version) {
        Application application = require(viewer, applicationId);
        JobVacancy vacancy = vacancyOf(viewer, application);
        if (application.getVersion() != version) {
            throw new ConcurrentUpdateException(
                    "Someone else updated this applicant after you opened it. The latest version is now showing.");
        }
        if (!application.getReviewStatus().awaitsRecruiter()) {
            throw new BusinessRuleException("Only applicants waiting for a decision can be sent to interview.");
        }
        UUID fromStage = application.getCurrentStageId();
        ReviewStatus fromReview = application.getReviewStatus();
        JobStage firstInterview = stages.findAllByJobIdOrderByPositionAsc(application.getJobId()).stream()
                .filter(stage -> stage.getStageType() == StageType.INTERVIEW)
                .findFirst().orElse(null);
        // Nobody enters an interview round before its scorecard is defined.
        scorecards.requireDefinedBeforeEntering(firstInterview);
        UUID interviewStage = firstInterview == null ? null : firstInterview.getId();
        Instant now = Instant.now();
        application.advanceToInterview(interviewStage, actorUserId, now);
        applications.saveAndFlush(application);
        events.save(ApplicationStageEvent.of(application, StageEventType.ADVANCED, fromStage, fromReview,
                actorUserId, null, Map.of(), now));
        return present(application, vacancy);
    }

    /**
     * Overrides an automated decision ({@code AUTO_REJECTED} or {@code AUTO_ADVANCED})
     * with a mandatory sanitized reason and records {@code DECISION_OVERRIDDEN}.
     * No email notifications are sent.
     */
    @Transactional
    public ApplicantReview overrideDecision(VacancyViewer viewer, UUID actorUserId, UUID applicationId,
                                            OverrideDecisionRequest request) {
        Application application = require(viewer, applicationId);
        JobVacancy vacancy = vacancyOf(viewer, application);
        if (application.getVersion() != request.version()) {
            throw new ConcurrentUpdateException(
                    "Someone else updated this applicant after you opened it. The latest version is now showing.");
        }
        String sanitizedReason = sanitizeOverrideReason(request.reason());
        UUID fromStage = application.getCurrentStageId();
        ReviewStatus fromReview = application.getReviewStatus();
        UUID targetStageId = resolveOverrideStage(application, request.targetStatus());
        Instant now = Instant.now();
        application.overrideDecision(new DecisionOverrideCommand(
                request.targetStatus(), targetStageId, actorUserId, sanitizedReason, now));
        applications.saveAndFlush(application);
        events.save(ApplicationStageEvent.of(application, StageEventType.DECISION_OVERRIDDEN,
                fromStage, fromReview, actorUserId, sanitizedReason, Map.of("overridden", true), now));
        return present(application, vacancy);
    }

    private String sanitizeOverrideReason(String rawReason) {
        if (rawReason == null || rawReason.isBlank()) {
            throw new InvalidRequestException("Provide a reason for overriding this decision.");
        }
        String sanitized = htmlSanitizer.sanitize(rawReason).trim();
        if (sanitized.isEmpty()) {
            throw new InvalidRequestException("Provide a reason containing text for overriding this decision.");
        }
        return sanitized;
    }

    private UUID resolveOverrideStage(Application application, ReviewStatus targetStatus) {
        List<JobStage> pipeline = stages.findAllByJobIdOrderByPositionAsc(application.getJobId());
        if (application.getReviewStatus() == ReviewStatus.AUTO_REJECTED
                && targetStatus == ReviewStatus.ADVANCED_BY_RECRUITER) {
            JobStage firstInterview = firstStage(pipeline, StageType.INTERVIEW);
            if (firstInterview != null) {
                scorecards.requireDefinedBeforeEntering(firstInterview);
                return firstInterview.getId();
            }
            JobStage screening = firstStage(pipeline, StageType.SCREENING);
            return screening == null ? null : screening.getId();
        }
        if (application.getReviewStatus() == ReviewStatus.AUTO_ADVANCED
                && targetStatus == ReviewStatus.MANUAL_REVIEW) {
            JobStage screening = firstStage(pipeline, StageType.SCREENING);
            return screening == null ? null : screening.getId();
        }
        return application.getCurrentStageId();
    }

    private static JobStage firstStage(List<JobStage> pipeline, StageType type) {
        return pipeline.stream()
                .filter(stage -> stage.getStageType() == type)
                .findFirst()
                .orElse(null);
    }

    private ApplicantReview present(Application application, JobVacancy vacancy) {
        List<JobStage> pipeline = stages.findAllByJobIdOrderByPositionAsc(vacancy.getId());
        boolean blind = screeningFacade.effectiveBlindMode(application.getTenantId(),
                vacancy.isBlindModeEnabled());
        boolean hidden = BlindMode.hidesIdentity(blind, stageTypeOf(application, pipeline));

        Candidate person = candidates.findById(application.getCandidateId())
                .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
        ApplicantReview.Candidate candidate = hidden
                ? new ApplicantReview.Candidate(blindLabel(application), null, null, null)
                : new ApplicantReview.Candidate(person.getFullName(), person.getEmail(), person.getContactNumber(),
                        person.getAddress());

        Map<UUID, String> stageNames = new HashMap<>();
        pipeline.forEach(stage -> stageNames.put(stage.getId(), stage.getName()));

        ScreeningBands bands = ScreeningBands.of(vacancy);
        CandidateCv cv = application.getCvId() == null
                ? null
                : cvs.findById(application.getCvId()).orElse(null);
        CvWarningResponse cvWarning = cv == null ? null : CvWarningResponse.forRecruiter(cv.getExtractionStatus());
        ApplicantReview.Score score = toReviewScore(application, bands, cvWarning != null);
        CandidateCvDetailsResponse cvDetails = toReviewCvDetails(application, hidden, cvWarning);
        return new ApplicantReview(
                candidate,
                new ApplicantReview.Application(application.getId(), application.getCreatedAt(),
                        application.getStatus().name(), application.getReviewStatus(), application.getDecidedAt(),
                        application.getVersion(),
                        new ApplicantReview.Vacancy(vacancy.getId(), vacancy.getTitle(), vacancy.getStatus().name(),
                                blind)),
                score,
                new ApplicantPage.Thresholds(bands.auto(), bands.manual(), bands.fromPipeline()),
                pipeline.stream().map(stage -> new ApplicantReview.Stage(stage.getId(), stage.getName(),
                        stage.getStageType().name(), stage.getPosition(), stage.getBenchmark())).toList(),
                application.getCurrentStageId(),
                history(application, stageNames),
                toReviewCv(cv, hidden, person),
                cvDetails,
                cvWarning);
    }

    private ApplicantReview.Score toReviewScore(Application application, ScreeningBands bands, boolean unsupportedCv) {
        if (unsupportedCv) {
            return new ApplicantReview.Score(
                    CvWarningResponse.UNSUPPORTED_CV_CODE, null, null, null,
                    bands.auto(), bands.manual(), null, null, List.of(), List.of());
        }
        return matchScores.findByApplicationId(application.getTenantId(), application.getId())
                .map(storedScore -> toScore(storedScore, bands))
                .orElse(null);
    }

    private CandidateCvDetailsResponse toReviewCvDetails(Application application, boolean hidden,
                                                         CvWarningResponse cvWarning) {
        if (application.getCvId() == null) {
            return null;
        }
        return (hidden
                ? cvDetailsService.findMaskedDetailsForCv(application.getCvId(), application.getCandidateId())
                : cvDetailsService.findDetailsForCv(application.getCvId(), application.getCandidateId()))
                .map(details -> details.withWarning(cvWarning))
                .orElse(null);
    }

    private static ApplicantReview.Cv toReviewCv(CandidateCv cv, boolean hidden, Candidate person) {
        if (cv == null) {
            return null;
        }
        return hidden
                ? new ApplicantReview.Cv(HIDDEN_CV_NAME, cv.getMimeType(), cv.getFileSizeBytes(),
                        BlindApplicationMasker.scrubText(cv.getExtractedText(),
                                person.getFullName(), person.getEmail()))
                : new ApplicantReview.Cv(cv.getFileName(), cv.getMimeType(), cv.getFileSizeBytes(), null);
    }

    /** The application's stage history in time order, each line marked System, Automatic or Manual. */
    @Transactional(readOnly = true)
    public List<ApplicantReview.HistoryEntry> history(VacancyViewer viewer, UUID applicationId) {
        Application application = require(viewer, applicationId);
        JobVacancy vacancy = vacancyOf(viewer, application);
        Map<UUID, String> stageNames = new HashMap<>();
        stages.findAllByJobIdOrderByPositionAsc(vacancy.getId())
                .forEach(stage -> stageNames.put(stage.getId(), stage.getName()));
        return history(application, stageNames);
    }

    /** The CV the candidate applied with — never one uploaded since. */
    @Transactional(readOnly = true)
    public CandidateCvService.CvDownloadPayload cv(VacancyViewer viewer, UUID applicationId) {
        Application application = require(viewer, applicationId);
        JobVacancy vacancy = vacancyOf(viewer, application);
        boolean blind = screeningFacade.effectiveBlindMode(application.getTenantId(), vacancy.isBlindModeEnabled());
        if (BlindMode.hidesIdentity(blind, stageTypeOf(application,
                stages.findAllByJobIdOrderByPositionAsc(vacancy.getId())))) {
            throw new BusinessRuleException("This vacancy hides who its applicants are until they reach Onboard, "
                    + "so the original CV can't be opened yet.");
        }
        if (application.getCvId() == null) {
            throw new ResourceNotFoundException("This application has no CV");
        }
        return cvService.loadCvResource(application.getCvId(), application.getCandidateId());
    }

    // ----------------------------------------------------------------- parts

    private Application require(VacancyViewer viewer, UUID applicationId) {
        return applications.findById(applicationId)
                .filter(application -> application.getTenantId().equals(viewer.tenantId()))
                .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
    }

    /** The application's vacancy, if its applicants are the viewer's to see; otherwise the application "does not exist". */
    private JobVacancy vacancyOf(VacancyViewer viewer, Application application) {
        try {
            return vacancyAccess.require(viewer, application.getJobId());
        } catch (ResourceNotFoundException ex) {
            throw new ResourceNotFoundException(NOT_FOUND);
        }
    }

    /** The type of the stage the application is in; null when it is in none of the vacancy's stages. */
    private static StageType stageTypeOf(Application application, List<JobStage> pipeline) {
        return pipeline.stream()
                .filter(stage -> stage.getId().equals(application.getCurrentStageId()))
                .map(JobStage::getStageType)
                .findFirst()
                .orElse(null);
    }

    /** The same "Applicant #n" the list shows: its place in the order the vacancy's applications arrived. */
    private String blindLabel(Application application) {
        Long seq = jdbc.queryForObject("""
                SELECT count(*) FROM applications
                WHERE tenant_id = :tenantId AND job_id = :jobId
                  AND (created_at, id) <= (:createdAt, :id)
                """, new MapSqlParameterSource()
                .addValue("tenantId", application.getTenantId())
                .addValue("jobId", application.getJobId())
                .addValue("createdAt", Timestamp.from(application.getCreatedAt()))
                .addValue("id", application.getId()), Long.class);
        return BlindMode.applicantLabel(seq == null ? 1 : seq);
    }

    private static ApplicantReview.Score toScore(StoredApplicationScore storedScore, ScreeningBands bands) {
        int overallScore = storedScore.finalScore();
        return new ApplicantReview.Score(
                "SCORED",
                overallScore,
                storedScore.semanticMatch(),
                bands.outcomeOf(overallScore).name(),
                bands.auto(),
                bands.manual(),
                storedScore.modelVersion(),
                storedScore.scoredAt(),
                storedScore.matchedSkills(),
                storedScore.missingSkills());
    }

    private List<ApplicantReview.HistoryEntry> history(Application application, Map<UUID, String> stageNames) {
        List<ApplicationStageEvent> lines = events.findAllByApplicationIdOrderByCreatedAtAscIdAsc(application.getId());
        Set<UUID> actorIds = new HashSet<>();
        lines.stream().map(ApplicationStageEvent::getActorUserId).filter(Objects::nonNull).forEach(actorIds::add);
        // One lookup for everyone named in the history, not one per line.
        Map<UUID, String> actors = new HashMap<>();
        for (User user : users.findAllById(actorIds)) {
            actors.put(user.getId(), (user.getFirstName() + " " + user.getLastName()).trim());
        }
        return lines.stream().map(line -> new ApplicantReview.HistoryEntry(
                line.getEventType().name(),
                line.getCreatedAt(),
                line.getFromStageId() == null ? null : stageNames.get(line.getFromStageId()),
                line.getToStageId() == null ? null : stageNames.get(line.getToStageId()),
                line.getFromReviewStatus(),
                line.getToReviewStatus(),
                line.getActorUserId() == null ? null : actors.getOrDefault(line.getActorUserId(), "A former member"),
                line.getReason(),
                line.getEventType() == StageEventType.AI_SCREENED ? scoreIn(line.getMetadata()) : null,
                Boolean.TRUE.equals(line.getMetadata().get("heldForScorecard")),
                HistoryOrigin.of(line.getEventType(), line.getActorUserId())))
                .toList();
    }

    private static Integer scoreIn(Map<String, Object> metadata) {
        return metadata.get("score") instanceof Number number ? number.intValue() : null;
    }
}

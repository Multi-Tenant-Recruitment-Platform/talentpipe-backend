package com.talentpipe.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.application.dto.ApplicantReview;
import com.talentpipe.application.dto.OverrideDecisionRequest;
import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.entity.ApplicationStageEvent;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.entity.StageEventType;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.application.repository.ApplicationStageEventRepository;
import com.talentpipe.auth.entity.User;
import com.talentpipe.auth.repository.UserRepository;
import com.talentpipe.ai.StructuredCvFields.EducationItem;
import com.talentpipe.candidate.dto.CandidateCvDetailsResponse;
import com.talentpipe.candidate.entity.Candidate;
import com.talentpipe.candidate.entity.CandidateCv;
import com.talentpipe.candidate.entity.CvDetailsStatus;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.repository.CandidateCvRepository;
import com.talentpipe.candidate.repository.CandidateRepository;
import com.talentpipe.candidate.service.CandidateCvDetailsService;
import com.talentpipe.candidate.service.CandidateCvService;
import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.ConcurrentUpdateException;
import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.common.exception.ScorecardRequiredException;
import com.talentpipe.common.util.HtmlSanitizer;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.entity.JobVacancy;
import com.talentpipe.job.entity.VacancyStatus;
import com.talentpipe.job.repository.JobStageRepository;
import com.talentpipe.job.service.JobScreeningFacade;
import com.talentpipe.job.service.VacancyAccess;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.matching.scoring.ApplicationMatchScoreRepository;
import com.talentpipe.matching.scoring.StoredApplicationScore;
import com.talentpipe.pipeline.entity.StageType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

/** One application as the recruiter's panel shows it, moving it to interview, and its CV. */
class ApplicantReviewServiceTest {

    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final VacancyAccess vacancyAccess = mock(VacancyAccess.class);
    private final CandidateRepository candidates = mock(CandidateRepository.class);
    private final ApplicationMatchScoreRepository matchScores = mock(ApplicationMatchScoreRepository.class);
    private final JobStageRepository stages = mock(JobStageRepository.class);
    private final ApplicationStageEventRepository events = mock(ApplicationStageEventRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final CandidateCvRepository cvs = mock(CandidateCvRepository.class);
    private final CandidateCvService cvService = mock(CandidateCvService.class);
    private final CandidateCvDetailsService cvDetailsService = mock(CandidateCvDetailsService.class);
    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final StageScorecards scorecards = mock(StageScorecards.class);
    private final JobScreeningFacade screeningFacade = mock(JobScreeningFacade.class);

    private final ApplicantReviewService service = new ApplicantReviewService(applications, vacancyAccess,
            candidates, matchScores, stages, events, users, cvs, cvService, cvDetailsService, jdbc, scorecards,
            screeningFacade, new HtmlSanitizer());

    private final UUID tenantId = UUID.randomUUID();
    private final UUID jobId = UUID.randomUUID();
    private final UUID cvId = UUID.randomUUID();
    private final UUID screeningStageId = UUID.randomUUID();
    private final UUID interviewStageId = UUID.randomUUID();
    private final VacancyViewer viewer = new VacancyViewer(tenantId, UUID.randomUUID(), true);

    private Application application;
    private JobVacancy vacancy;

    @BeforeEach
    void anApplicationTheViewerMaySee() {
        application = new Application(jobId, UUID.randomUUID(), tenantId, cvId);
        ReflectionTestUtils.setField(application, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(application, "createdAt", Instant.parse("2026-11-01T10:00:00Z"));
        when(applications.findById(application.getId())).thenReturn(Optional.of(application));

        vacancy = mock(JobVacancy.class);
        when(vacancy.getId()).thenReturn(jobId);
        when(vacancy.getTitle()).thenReturn("Backend Engineer");
        when(vacancy.getStatus()).thenReturn(VacancyStatus.PUBLISHED);
        when(vacancy.getAutoThreshold()).thenReturn(85);
        when(vacancy.getManualThreshold()).thenReturn(65);
        when(vacancyAccess.require(viewer, jobId)).thenReturn(vacancy);

        Candidate person = mock(Candidate.class);
        when(person.getFullName()).thenReturn("Ann Perera");
        when(person.getEmail()).thenReturn("ann@example.com");
        when(person.getContactNumber()).thenReturn("+94 77 000 0000");
        when(person.getAddress()).thenReturn("Colombo");
        when(candidates.findById(application.getCandidateId())).thenReturn(Optional.of(person));

        JobStage screening = stage(screeningStageId, "Screening", StageType.SCREENING, 1);
        JobStage interview = stage(interviewStageId, "Interview", StageType.INTERVIEW, 2);
        when(stages.findAllByJobIdOrderByPositionAsc(jobId)).thenReturn(List.of(screening, interview));

        CandidateCv cv = mock(CandidateCv.class);
        when(cv.getFileName()).thenReturn("ann.pdf");
        when(cv.getMimeType()).thenReturn("application/pdf");
        when(cv.getFileSizeBytes()).thenReturn(1024L);
        when(cv.getExtractedText()).thenReturn(
                "ANN PERERA\nann@example.com, +94 77 000 0000\nBSc, UNIVERSITY OF COLOMBO\nJava developer");
        when(cvs.findById(cvId)).thenReturn(Optional.of(cv));

        when(matchScores.findByApplicationId(tenantId, application.getId())).thenReturn(Optional.empty());
        when(events.findAllByApplicationIdOrderByCreatedAtAscIdAsc(application.getId())).thenReturn(List.of());
        when(users.findAllById(any())).thenReturn(List.of());
    }

    private static JobStage stage(UUID id, String name, StageType type, int position) {
        JobStage stage = mock(JobStage.class);
        when(stage.getId()).thenReturn(id);
        when(stage.getName()).thenReturn(name);
        when(stage.getStageType()).thenReturn(type);
        when(stage.getPosition()).thenReturn(position);
        when(stage.getBenchmark()).thenReturn(type == StageType.INTERVIEW ? 75 : null);
        return stage;
    }

    // ------------------------------------------------------------------ review

    @Test
    void theReview_showsTheCandidate_theVacancy_itsStages_andTheCv() {
        ApplicantReview review = service.review(viewer, application.getId());

        assertThat(review.candidate()).isEqualTo(
                new ApplicantReview.Candidate("Ann Perera", "ann@example.com", "+94 77 000 0000", "Colombo"));
        assertThat(review.application().vacancy())
                .isEqualTo(new ApplicantReview.Vacancy(jobId, "Backend Engineer", "PUBLISHED", false));
        assertThat(review.application().reviewStatus()).isEqualTo(ReviewStatus.PENDING_SCREENING);
        assertThat(review.thresholds().auto()).isEqualTo(85);
        assertThat(review.stages()).extracting(ApplicantReview.Stage::name).containsExactly("Screening", "Interview");
        assertThat(review.stages()).extracting(ApplicantReview.Stage::benchmark).containsExactly(null, 75);
        assertThat(review.cv()).isEqualTo(new ApplicantReview.Cv("ann.pdf", "application/pdf", 1024L, null));
        assertThat(review.score()).isNull();
        assertThat(review.history()).isEmpty();
    }

    @Test
    void inCompanyWideBlindMode_theCandidateIsOnlyTheirArrivalNumber() {
        // The vacancy itself is not blind; the company setting turns blind hiring on.
        when(screeningFacade.effectiveBlindMode(tenantId, false)).thenReturn(true);
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class))).thenReturn(3L);

        ApplicantReview review = service.review(viewer, application.getId());

        assertThat(review.candidate()).isEqualTo(new ApplicantReview.Candidate("Applicant #3", null, null, null));
        assertThat(review.application().vacancy().blindMode()).isTrue();
    }

    /** Neither the CV's file name nor its text may say who the candidate is (BR-9). */
    @Test
    void inBlindMode_theCvIsMasked() {
        when(screeningFacade.effectiveBlindMode(tenantId, false)).thenReturn(true);
        CandidateCvDetailsResponse maskedDetails = new CandidateCvDetailsResponse(
                cvId, CvDetailsStatus.EXTRACTED, false, null, null, null, null, "Backend dev", 5,
                List.of("Java"), List.of(), List.of(new EducationItem("BSc", "CS", null, 2020)),
                List.of(), List.of("English"), null, null, 0L, null);
        when(cvDetailsService.findMaskedDetailsForCv(cvId, application.getCandidateId()))
                .thenReturn(Optional.of(maskedDetails));

        ApplicantReview review = service.review(viewer, application.getId());

        assertThat(review.cv().fileName()).isEqualTo("CV");
        assertThat(review.cv().maskedText()).contains("Java developer");
        assertThat(review.cvDetails().fullName()).isNull();
        assertThat(review.cvDetails().education().get(0).institution()).isNull();
        assertThat(review.toString())
                .doesNotContainIgnoringCase("perera")
                .doesNotContain("ann@example.com")
                .doesNotContain("77 000 0000")
                .doesNotContainIgnoringCase("of colombo");
    }

    @Test
    void unsupportedCv_returnsWarningAndNullScoreNeverZero() {
        CandidateCv scanned = mock(CandidateCv.class);
        when(scanned.getFileName()).thenReturn("scan.pdf");
        when(scanned.getMimeType()).thenReturn("application/pdf");
        when(scanned.getFileSizeBytes()).thenReturn(2048L);
        when(scanned.getExtractionStatus()).thenReturn(CvExtractionStatus.EMPTY_OR_SCANNED);
        when(cvs.findById(cvId)).thenReturn(Optional.of(scanned));

        ApplicantReview review = service.review(viewer, application.getId());

        assertThat(review.cvWarning()).isNotNull();
        assertThat(review.cvWarning().code()).isEqualTo("UNSUPPORTED_CV");
        assertThat(review.cvWarning().label()).isEqualTo("Unsupported CV");
        assertThat(review.score()).isNotNull();
        assertThat(review.score().status()).isEqualTo("UNSUPPORTED_CV");
        assertThat(review.score().overallScore()).isNull();
        assertThat(review.score().semanticMatch()).isNull();
        verify(matchScores, never()).findByApplicationId(any(), any());
    }

    @Test
    void inBlindMode_theOriginalCv_cannotBeOpened() {
        when(screeningFacade.effectiveBlindMode(tenantId, false)).thenReturn(true);
        UUID applicationId = application.getId();

        assertThatThrownBy(() -> service.cv(viewer, applicationId)).isInstanceOf(BusinessRuleException.class);
        verify(cvService, never()).loadCvResource(any(), any());
    }

    @Test
    void inBlindMode_withNoCountBack_theFirstLabelIsUsed() {
        when(screeningFacade.effectiveBlindMode(tenantId, false)).thenReturn(true);
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class))).thenReturn(null);

        assertThat(service.review(viewer, application.getId()).candidate().name()).isEqualTo("Applicant #1");
    }

    @Test
    void inBlindMode_anApplicantShortlistedAtInterview_staysHidden() {
        application.changeStatus(ApplicationStatus.SHORTLISTED, null, Instant.now());
        ReflectionTestUtils.setField(application, "currentStageId", interviewStageId);
        when(screeningFacade.effectiveBlindMode(tenantId, false)).thenReturn(true);
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class))).thenReturn(2L);

        ApplicantReview review = service.review(viewer, application.getId());

        assertThat(review.candidate()).isEqualTo(new ApplicantReview.Candidate("Applicant #2", null, null, null));
    }

    @Test
    void inBlindMode_anOnboardApplicantShowsTheirIdentity() {
        UUID onboardStageId = UUID.randomUUID();
        JobStage screening = stage(screeningStageId, "Screening", StageType.SCREENING, 1);
        JobStage interview = stage(interviewStageId, "Interview", StageType.INTERVIEW, 2);
        JobStage onboard = stage(onboardStageId, "Onboard", StageType.ONBOARD, 3);
        when(stages.findAllByJobIdOrderByPositionAsc(jobId)).thenReturn(List.of(screening, interview, onboard));
        ReflectionTestUtils.setField(application, "currentStageId", onboardStageId);
        when(screeningFacade.effectiveBlindMode(tenantId, false)).thenReturn(true);
        CandidateCvDetailsResponse revealedDetails = new CandidateCvDetailsResponse(
                cvId, CvDetailsStatus.EXTRACTED, false, "Ann Perera", "ann@example.com",
                "+94 77 000 0000", "Colombo", "Backend dev", 5, List.of("Java"), List.of(),
                List.of(new EducationItem("BSc", "CS", "University of Colombo", 2020)),
                List.of(), List.of("English"), null, null, 0L, null);
        when(cvDetailsService.findDetailsForCv(cvId, application.getCandidateId()))
                .thenReturn(Optional.of(revealedDetails));

        ApplicantReview review = service.review(viewer, application.getId());

        assertThat(review.candidate()).isEqualTo(
                new ApplicantReview.Candidate("Ann Perera", "ann@example.com", "+94 77 000 0000", "Colombo"));
        assertThat(review.application().vacancy().blindMode()).isTrue();
        assertThat(review.cv()).isEqualTo(new ApplicantReview.Cv("ann.pdf", "application/pdf", 1024L, null));
        assertThat(review.cvDetails().fullName()).isEqualTo("Ann Perera");
        assertThat(review.cvDetails().education().get(0).institution()).isEqualTo("University of Colombo");

        service.cv(viewer, application.getId());
        verify(cvService).loadCvResource(cvId, application.getCandidateId());
    }

    @Test
    void anApplicationWithoutACv_hasNoCvOnTheReview() {
        Application noCv = new Application(jobId, application.getCandidateId(), tenantId, null);
        ReflectionTestUtils.setField(noCv, "id", UUID.randomUUID());
        when(applications.findById(noCv.getId())).thenReturn(Optional.of(noCv));

        assertThat(service.review(viewer, noCv.getId()).cv()).isNull();
    }

    @Test
    void theScore_reflectsLiveVectorSimilarityAndCurrentThresholds() {
        Instant scoredAt = Instant.parse("2026-12-26T10:00:00Z");
        when(matchScores.findByApplicationId(tenantId, application.getId()))
                .thenReturn(Optional.of(new StoredApplicationScore(
                        application.getId(), 78, 72, 0.865, "gemini-embedding-001",
                        List.of("Java"), List.of("Kubernetes"), scoredAt)));

        ApplicantReview.Score score = service.review(viewer, application.getId()).score();

        assertThat(score).isEqualTo(new ApplicantReview.Score(
                "SCORED", 78, 72, "MANUAL_REVIEW", 85, 65, "gemini-embedding-001", scoredAt,
                List.of("Java"), List.of("Kubernetes")));
    }

    @Test
    void theHistory_namesStagesAndPeople_andShowsTheScoreOnAScreeningLine() {
        UUID recruiterId = UUID.randomUUID();
        UUID formerId = UUID.randomUUID();
        application.applyScreening(ReviewStatus.MANUAL_REVIEW, screeningStageId);
        ApplicationStageEvent screened = ApplicationStageEvent.of(application, StageEventType.AI_SCREENED, null,
                ReviewStatus.PENDING_SCREENING, null, null,
                Map.of("score", 72, "heldForScorecard", true), Instant.now());
        application.advanceToInterview(interviewStageId, recruiterId, Instant.now());
        ApplicationStageEvent advanced = ApplicationStageEvent.of(application, StageEventType.ADVANCED,
                screeningStageId, ReviewStatus.MANUAL_REVIEW, recruiterId, null, Map.of(), Instant.now());
        ApplicationStageEvent byFormer = ApplicationStageEvent.of(application, StageEventType.ADVANCED,
                interviewStageId, ReviewStatus.ADVANCED_BY_RECRUITER, formerId, "note", Map.of(), Instant.now());
        when(events.findAllByApplicationIdOrderByCreatedAtAscIdAsc(application.getId()))
                .thenReturn(List.of(screened, advanced, byFormer));
        User recruiter = mock(User.class);
        when(recruiter.getId()).thenReturn(recruiterId);
        when(recruiter.getFirstName()).thenReturn("Rita");
        when(recruiter.getLastName()).thenReturn("Silva");
        when(users.findAllById(Set.of(recruiterId, formerId))).thenReturn(List.of(recruiter));

        List<ApplicantReview.HistoryEntry> history = service.review(viewer, application.getId()).history();

        assertThat(history).extracting(ApplicantReview.HistoryEntry::score).containsExactly(72, null, null);
        assertThat(history).extracting(ApplicantReview.HistoryEntry::heldForScorecard)
                .containsExactly(true, false, false);
        assertThat(history).extracting(ApplicantReview.HistoryEntry::actorName)
                .containsExactly(null, "Rita Silva", "A former member");
        assertThat(history.get(1).fromStage()).isEqualTo("Screening");
        assertThat(history.get(1).toStage()).isEqualTo("Interview");
        assertThat(history.get(0).fromStage()).isNull();
    }

    @Test
    void anotherCompanysApplication_doesNotExist() {
        VacancyViewer stranger = new VacancyViewer(UUID.randomUUID(), UUID.randomUUID(), true);
        UUID applicationId = application.getId();

        assertThatThrownBy(() -> service.review(stranger, applicationId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void anApplicationOnAVacancyTheViewerDoesNotWorkOn_doesNotExist() {
        when(vacancyAccess.require(viewer, jobId)).thenThrow(new ResourceNotFoundException("Job not found"));
        UUID applicationId = application.getId();

        assertThatThrownBy(() -> service.review(viewer, applicationId))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Application not found");
    }

    @Test
    void anApplicationWhoseCandidateIsGone_doesNotExist() {
        when(candidates.findById(application.getCandidateId())).thenReturn(Optional.empty());
        UUID applicationId = application.getId();

        assertThatThrownBy(() -> service.review(viewer, applicationId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // -------------------------------------------------------- advance to interview

    @Test
    void anApplicantInManualReview_isSentToTheFirstInterviewStage_andItIsRecorded() {
        application.applyScreening(ReviewStatus.MANUAL_REVIEW, screeningStageId);
        UUID actor = UUID.randomUUID();

        ApplicantReview review = service.advanceToInterview(viewer, actor, application.getId(), 0);

        assertThat(review.application().reviewStatus()).isEqualTo(ReviewStatus.ADVANCED_BY_RECRUITER);
        assertThat(review.currentStageId()).isEqualTo(interviewStageId);
        verify(applications).saveAndFlush(application);
        ArgumentCaptor<ApplicationStageEvent> line = ArgumentCaptor.forClass(ApplicationStageEvent.class);
        verify(events).save(line.capture());
        assertThat(line.getValue().getEventType()).isEqualTo(StageEventType.ADVANCED);
        assertThat(line.getValue().getFromStageId()).isEqualTo(screeningStageId);
        assertThat(line.getValue().getActorUserId()).isEqualTo(actor);
    }

    @Test
    void anInterviewRoundWithoutAScorecard_takesNobody_andNothingChanges() {
        application.applyScreening(ReviewStatus.MANUAL_REVIEW, screeningStageId);
        UUID applicationId = application.getId();
        UUID actor = UUID.randomUUID();
        doThrow(new ScorecardRequiredException(interviewStageId))
                .when(scorecards).requireDefinedBeforeEntering(argThat(stage -> interviewStageId.equals(stage.getId())));

        assertThatThrownBy(() -> service.advanceToInterview(viewer, actor, applicationId, 0))
                .isInstanceOf(ScorecardRequiredException.class)
                .hasMessage("The scorecard for this interview has not been defined yet; "
                        + "please define it before advancing candidates to the interview stage.");

        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.MANUAL_REVIEW);
        assertThat(application.getCurrentStageId()).isEqualTo(screeningStageId);
        verify(applications, never()).saveAndFlush(any());
        verify(events, never()).save(any());
    }

    @Test
    void anApplicantChangedSinceTheRecruiterLooked_isRefused() {
        application.applyScreening(ReviewStatus.MANUAL_REVIEW, screeningStageId);
        UUID applicationId = application.getId();
        UUID actor = UUID.randomUUID();

        assertThatThrownBy(() -> service.advanceToInterview(viewer, actor, applicationId, 7))
                .isInstanceOf(ConcurrentUpdateException.class);
        verify(applications, never()).saveAndFlush(any());
    }

    @Test
    void aNewApplicant_isSentToTheFirstInterviewStage() {
        ApplicantReview review = service.advanceToInterview(viewer, UUID.randomUUID(), application.getId(), 0);

        assertThat(review.application().reviewStatus()).isEqualTo(ReviewStatus.ADVANCED_BY_RECRUITER);
        assertThat(review.currentStageId()).isEqualTo(interviewStageId);
        ArgumentCaptor<ApplicationStageEvent> line = ArgumentCaptor.forClass(ApplicationStageEvent.class);
        verify(events).save(line.capture());
        assertThat(line.getValue().getFromReviewStatus()).isEqualTo(ReviewStatus.PENDING_SCREENING);
    }

    @Test
    void anApplicantAlreadyDecidedOn_cannotBeSentToInterview() {
        application.applyScreening(ReviewStatus.REJECTED, screeningStageId);
        UUID applicationId = application.getId();
        UUID actor = UUID.randomUUID();

        assertThatThrownBy(() -> service.advanceToInterview(viewer, actor, applicationId, 0))
                .isInstanceOf(BusinessRuleException.class);
        verify(events, never()).save(any());
    }

    // -------------------------------------------------------- override decision

    @Test
    void overrideDecision_autoRejectedToInterview_sanitizesReasonAndRecordsEvent() {
        application.applyScreening(ReviewStatus.AUTO_REJECTED, screeningStageId);
        UUID actor = UUID.randomUUID();
        OverrideDecisionRequest request = new OverrideDecisionRequest(
                ReviewStatus.ADVANCED_BY_RECRUITER, 0L, "<b>Strong</b> open-source track record");

        ApplicantReview review = service.overrideDecision(viewer, actor, application.getId(), request);

        assertThat(review.application().reviewStatus()).isEqualTo(ReviewStatus.ADVANCED_BY_RECRUITER);
        assertThat(review.application().status()).isEqualTo("SHORTLISTED");
        assertThat(review.currentStageId()).isEqualTo(interviewStageId);
        ArgumentCaptor<ApplicationStageEvent> line = ArgumentCaptor.forClass(ApplicationStageEvent.class);
        verify(events).save(line.capture());
        assertThat(line.getValue().getEventType()).isEqualTo(StageEventType.DECISION_OVERRIDDEN);
        assertThat(line.getValue().getFromReviewStatus()).isEqualTo(ReviewStatus.AUTO_REJECTED);
        assertThat(line.getValue().getToReviewStatus()).isEqualTo(ReviewStatus.ADVANCED_BY_RECRUITER);
        assertThat(line.getValue().getReason()).isEqualTo("Strong open-source track record");
        assertThat(line.getValue().getMetadata()).containsEntry("overridden", true);
    }

    @Test
    void overrideDecision_autoAdvancedToManualReview_movesBackToScreening() {
        application.applyScreening(ReviewStatus.AUTO_ADVANCED, interviewStageId);
        UUID actor = UUID.randomUUID();

        ApplicantReview review = service.overrideDecision(viewer, actor, application.getId(),
                new OverrideDecisionRequest(ReviewStatus.MANUAL_REVIEW, 0L, "Verify tenure dates"));

        assertThat(review.application().reviewStatus()).isEqualTo(ReviewStatus.MANUAL_REVIEW);
        assertThat(review.application().status()).isEqualTo("IN_REVIEW");
        assertThat(review.currentStageId()).isEqualTo(screeningStageId);
    }

    @Test
    void overrideDecision_autoAdvancedToRejected_recordsDecisionOverridden() {
        application.applyScreening(ReviewStatus.AUTO_ADVANCED, interviewStageId);
        UUID actor = UUID.randomUUID();

        ApplicantReview review = service.overrideDecision(viewer, actor, application.getId(),
                new OverrideDecisionRequest(ReviewStatus.REJECTED, 0L, "Missing required license"));

        assertThat(review.application().reviewStatus()).isEqualTo(ReviewStatus.REJECTED);
        assertThat(review.application().status()).isEqualTo("REJECTED");
    }

    @Test
    void overrideDecision_htmlOnlyReason_isRejectedWith400() {
        application.applyScreening(ReviewStatus.AUTO_REJECTED, screeningStageId);
        UUID applicationId = application.getId();
        UUID actor = UUID.randomUUID();
        OverrideDecisionRequest htmlOnly = new OverrideDecisionRequest(
                ReviewStatus.ADVANCED_BY_RECRUITER, 0L, "<script>alert(1)</script>   ");

        assertThatThrownBy(() -> service.overrideDecision(viewer, actor, applicationId, htmlOnly))
                .isInstanceOf(InvalidRequestException.class);
        verify(applications, never()).saveAndFlush(any());
    }

    @Test
    void overrideDecision_staleVersion_throwsConflict() {
        application.applyScreening(ReviewStatus.AUTO_REJECTED, screeningStageId);
        UUID applicationId = application.getId();
        UUID actor = UUID.randomUUID();
        OverrideDecisionRequest stale = new OverrideDecisionRequest(
                ReviewStatus.ADVANCED_BY_RECRUITER, 5L, "Valid reason");

        assertThatThrownBy(() -> service.overrideDecision(viewer, actor, applicationId, stale))
                .isInstanceOf(ConcurrentUpdateException.class);
        verify(applications, never()).saveAndFlush(any());
    }

    @Test
    void overrideDecision_illegalTargetOnAutoAdvanced_reportsTransitionErrorNotScorecard() {
        application.applyScreening(ReviewStatus.AUTO_ADVANCED, interviewStageId);
        UUID applicationId = application.getId();
        UUID actor = UUID.randomUUID();
        OverrideDecisionRequest illegal = new OverrideDecisionRequest(
                ReviewStatus.ADVANCED_BY_RECRUITER, 0L, "Wrong target");

        assertThatThrownBy(() -> service.overrideDecision(viewer, actor, applicationId, illegal))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Cannot override AUTO_ADVANCED to ADVANCED_BY_RECRUITER");
        verify(scorecards, never()).requireDefinedBeforeEntering(any());
    }

    // --------------------------------------------------------------------- cv

    @Test
    void theCv_isTheOneTheCandidateAppliedWith() {
        CandidateCvService.CvDownloadPayload payload =
                new CandidateCvService.CvDownloadPayload("ann.pdf", "application/pdf", new byte[] {1});
        when(cvService.loadCvResource(cvId, application.getCandidateId())).thenReturn(payload);

        assertThat(service.cv(viewer, application.getId())).isSameAs(payload);
    }

    @Test
    void anApplicationWithoutACv_hasNoCvToServe() {
        Application noCv = new Application(jobId, application.getCandidateId(), tenantId, null);
        ReflectionTestUtils.setField(noCv, "id", UUID.randomUUID());
        when(applications.findById(noCv.getId())).thenReturn(Optional.of(noCv));
        UUID applicationId = noCv.getId();

        assertThatThrownBy(() -> service.cv(viewer, applicationId))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("This application has no CV");
    }
}

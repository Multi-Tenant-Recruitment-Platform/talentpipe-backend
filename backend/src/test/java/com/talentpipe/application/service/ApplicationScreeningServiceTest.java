package com.talentpipe.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ApplicationScore;
import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.entity.ScreeningResult;
import com.talentpipe.application.entity.ScreeningStatus;
import com.talentpipe.application.entity.StageEventType;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.application.repository.ApplicationScoreRepository;
import com.talentpipe.application.screening.ApplicationScreener;
import com.talentpipe.application.screening.ScreeningInput;
import com.talentpipe.application.screening.ScreeningUnavailableException;
import com.talentpipe.candidate.dto.ApplicantSummary;
import com.talentpipe.candidate.entity.CandidateCv;
import com.talentpipe.candidate.repository.CandidateCvRepository;
import com.talentpipe.candidate.service.CandidateScreeningFacade;
import com.talentpipe.job.entity.JobScreeningCriteria;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.entity.JobVacancy;
import com.talentpipe.job.entity.MatchingRequirement;
import com.talentpipe.job.entity.VacancyContent;
import com.talentpipe.job.repository.JobScreeningCriteriaRepository;
import com.talentpipe.job.repository.JobVacancyRepository;
import com.talentpipe.notification.entity.NotificationType;
import com.talentpipe.notification.event.NotificationRequestedEvent;
import com.talentpipe.pipeline.entity.StageType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/** How one application is screened, and what its verdict does to it. */
@SuppressWarnings("unchecked")
class ApplicationScreeningServiceTest {

    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final ApplicationScoreRepository scores = mock(ApplicationScoreRepository.class);
    private final JobVacancyRepository vacancies = mock(JobVacancyRepository.class);
    private final CandidateCvRepository cvs = mock(CandidateCvRepository.class);
    private final JobScreeningCriteriaRepository criteria = mock(JobScreeningCriteriaRepository.class);
    private final ApplicationHistoryRecorder history = mock(ApplicationHistoryRecorder.class);
    private final ObjectProvider<ApplicationScreener> screeners = mock(ObjectProvider.class);
    private final ApplicationScreener screener = mock(ApplicationScreener.class);

    private final StageScorecards scorecards = mock(StageScorecards.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final CandidateScreeningFacade candidateScreening = mock(CandidateScreeningFacade.class);

    private final ApplicationScreeningService service = new ApplicationScreeningService(applications, scores,
            vacancies, cvs, criteria, history, screeners, mock(PlatformTransactionManager.class), scorecards, events,
            candidateScreening);

    private final UUID jobId = UUID.randomUUID();
    private final UUID cvId = UUID.randomUUID();
    private final UUID interviewStage = UUID.randomUUID();
    private final UUID screeningStage = UUID.randomUUID();
    private Application application;
    private JobVacancy vacancy;
    private VacancyContent content;

    @BeforeEach
    void anApplicationToAVacancyThatScreens() {
        application = new Application(jobId, UUID.randomUUID(), UUID.randomUUID(), cvId);
        ReflectionTestUtils.setField(application, "id", UUID.randomUUID());
        when(applications.findById(application.getId())).thenReturn(Optional.of(application));

        content = mock(VacancyContent.class);
        when(content.jobDescription()).thenReturn("Build services");
        when(content.requiredSkills()).thenReturn(List.of("Java"));
        when(content.preferredSkills()).thenReturn(List.of("Kafka"));
        vacancy = mock(JobVacancy.class);
        when(vacancy.getId()).thenReturn(jobId);
        when(vacancy.content()).thenReturn(content);
        when(vacancy.isAiScreeningEnabled()).thenReturn(true);
        // Not on a pipeline: judged against the default thresholds, 80 and 70.
        when(vacancy.getAutoThreshold()).thenReturn(null);
        when(vacancy.getManualThreshold()).thenReturn(null);
        when(vacancies.findById(jobId)).thenReturn(Optional.of(vacancy));

        CandidateCv cv = mock(CandidateCv.class);
        when(cv.getExtractedText()).thenReturn("Java developer");
        when(cvs.findById(cvId)).thenReturn(Optional.of(cv));

        when(screeners.getIfAvailable()).thenReturn(screener);
        when(scores.findByApplicationId(application.getId())).thenReturn(Optional.empty());
        when(candidateScreening.findApplicantSummaries(any())).thenReturn(Map.of());
        JobStage interview = stage(interviewStage);
        JobStage screening = stage(screeningStage);
        when(history.firstStageOfType(jobId, StageType.INTERVIEW)).thenReturn(Optional.of(interview));
        // The vacancy's first interview round has its scorecard, unless a test says otherwise.
        when(scorecards.isDefinedFor(interview)).thenReturn(true);
        when(history.firstStageOfType(jobId, StageType.SCREENING)).thenReturn(Optional.of(screening));
    }

    private static JobStage stage(UUID id) {
        JobStage stage = mock(JobStage.class);
        when(stage.getId()).thenReturn(id);
        return stage;
    }

    private static ScreeningResult scored(int score) {
        return new ScreeningResult(score, "summary", List.of("s"), List.of("g"), List.of(), "model-1", "p1", false);
    }

    private UUID id() {
        return application.getId();
    }

    // ------------------------------------------------------------- nothing to do

    @Test
    void withScreeningSwitchedOff_nothingIsTouched() {
        when(screeners.getIfAvailable()).thenReturn(null);

        assertThat(service.screen(id())).isEqualTo(ApplicationScreeningService.Result.NO_SCREENER);

        verify(applications, never()).findById(any());
    }

    @Test
    void aMissingApplication_isNotFound() {
        UUID missing = UUID.randomUUID();
        when(applications.findById(missing)).thenReturn(Optional.empty());

        assertThat(service.screen(missing)).isEqualTo(ApplicationScreeningService.Result.NOT_FOUND);
    }

    @Test
    void anApplicationWhoseVacancyIsGone_isNotFound() {
        when(vacancies.findById(jobId)).thenReturn(Optional.empty());

        assertThat(service.screen(id())).isEqualTo(ApplicationScreeningService.Result.NOT_FOUND);
        verify(screener, never()).screen(any());
    }

    @Test
    void aVacancyThatDoesNotScreen_sendsItsApplicantsToManualReview() {
        when(vacancy.isAiScreeningEnabled()).thenReturn(false);

        assertThat(service.screen(id())).isEqualTo(ApplicationScreeningService.Result.SKIPPED);

        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.MANUAL_REVIEW);
        verify(screener, never()).screen(any());
        verify(history).recordScreening(eq(application), eq(StageEventType.SCREENING_SKIPPED), isNull(),
                eq(ReviewStatus.PENDING_SCREENING), any(), anyMap());
    }

    @Test
    void aSkippedApplicationAlreadyDecided_getsNoSecondHistoryLine() {
        when(vacancy.isAiScreeningEnabled()).thenReturn(false);
        application.applyScreening(ReviewStatus.MANUAL_REVIEW, null);

        assertThat(service.screen(id())).isEqualTo(ApplicationScreeningService.Result.SKIPPED);

        verify(history, never()).recordScreening(any(), any(), any(), any(), any(), anyMap());
    }

    // ------------------------------------------------------------------ scored

    @Test
    void aHighScore_autoAdvancesToTheFirstInterviewStage() {
        when(screener.screen(any())).thenReturn(scored(92));

        assertThat(service.screen(id())).isEqualTo(ApplicationScreeningService.Result.SCORED);

        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.AUTO_ADVANCED);
        assertThat(application.getCurrentStageId()).isEqualTo(interviewStage);
        ArgumentCaptor<ApplicationScore> saved = ArgumentCaptor.forClass(ApplicationScore.class);
        verify(scores).save(saved.capture());
        assertThat(saved.getValue().getOverallScore()).isEqualTo(92);
        assertThat(saved.getValue().getStatus()).isEqualTo(ScreeningStatus.SCORED);
        ArgumentCaptor<Map<String, Object>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(history).recordScreening(eq(application), eq(StageEventType.AI_SCREENED), isNull(),
                eq(ReviewStatus.PENDING_SCREENING), isNull(), metadata.capture());
        assertThat(metadata.getValue())
                .containsEntry("score", 92)
                .containsEntry("outcome", "AUTO_ADVANCED")
                .containsEntry("thresholdsFromPipeline", false)
                .containsEntry("modelVersion", "model-1")
                .doesNotContainKey("heldForScorecard");
    }

    @Test
    void aHighScore_isHeldInScreening_whileTheInterviewRoundHasNoScorecard() {
        when(scorecards.isDefinedFor(any())).thenReturn(false);
        when(screener.screen(any())).thenReturn(scored(92));

        assertThat(service.screen(id())).isEqualTo(ApplicationScreeningService.Result.SCORED);

        // Still marked advanced, so a recruiter sees who passed; but nobody enters the round yet.
        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.AUTO_ADVANCED);
        assertThat(application.getCurrentStageId()).isEqualTo(screeningStage);
        ArgumentCaptor<Map<String, Object>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(history).recordScreening(eq(application), eq(StageEventType.AI_SCREENED), isNull(),
                eq(ReviewStatus.PENDING_SCREENING), isNull(), metadata.capture());
        assertThat(metadata.getValue())
                .containsEntry("outcome", "AUTO_ADVANCED")
                .containsEntry("heldForScorecard", true);
    }

    @Test
    void aMiddlingScore_staysInScreening_forManualReview() {
        when(vacancy.getAutoThreshold()).thenReturn(90);
        when(vacancy.getManualThreshold()).thenReturn(60);
        when(screener.screen(any())).thenReturn(scored(75));

        service.screen(id());

        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.MANUAL_REVIEW);
        assertThat(application.getCurrentStageId()).isEqualTo(screeningStage);
    }

    @Test
    void withoutAnInterviewStage_anAdvancedApplicantWaitsInScreening() {
        when(history.firstStageOfType(jobId, StageType.INTERVIEW)).thenReturn(Optional.empty());
        when(screener.screen(any())).thenReturn(scored(95));

        service.screen(id());

        assertThat(application.getCurrentStageId()).isEqualTo(screeningStage);
    }

    @Test
    void anEarlierScoreRow_isUpdated_notDuplicated() {
        ApplicationScore existing = ApplicationScore.createFailed(id(), application.getTenantId(), "earlier");
        when(scores.findByApplicationId(id())).thenReturn(Optional.of(existing));
        when(screener.screen(any())).thenReturn(scored(50));

        service.screen(id());

        verify(scores).save(existing);
        assertThat(existing.getOverallScore()).isEqualTo(50);
        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.REJECTED);
    }

    @Test
    void theScreenerIsGiven_theCvText_theAdvert_andTheSkillsWithPreferredAtHalfWeight() {
        when(vacancy.isBlindModeEnabled()).thenReturn(true);
        when(screener.screen(any())).thenReturn(scored(80));

        service.screen(id());

        ArgumentCaptor<ScreeningInput> input = ArgumentCaptor.forClass(ScreeningInput.class);
        verify(screener).screen(input.capture());
        assertThat(input.getValue().cvText()).isEqualTo("Java developer");
        assertThat(input.getValue().jobDescription()).isEqualTo("Build services");
        assertThat(input.getValue().blindMode()).isTrue();
        assertThat(input.getValue().criteria()).containsExactly(
                new ScreeningInput.Criterion("Java", 1, true),
                new ScreeningInput.Criterion("Kafka", 0.5, false));
    }

    @Test
    void withIdealMatching_theScreenerIsGivenItsWeightedSkills_skippingUnweightedOnes() {
        when(vacancy.isIdealMatchingEnabled()).thenReturn(true);
        JobScreeningCriteria spring = criterion("Spring", new BigDecimal("0.7"), MatchingRequirement.MUST_HAVE);
        JobScreeningCriteria zero = criterion("COBOL", BigDecimal.ZERO, MatchingRequirement.MUST_HAVE);
        JobScreeningCriteria none = criterion("Go", null, MatchingRequirement.MUST_HAVE);
        when(criteria.findAllByJobIdOrderByPositionAscNameAsc(jobId)).thenReturn(List.of(spring, zero, none));
        when(screener.screen(any())).thenReturn(scored(80));

        service.screen(id());

        ArgumentCaptor<ScreeningInput> input = ArgumentCaptor.forClass(ScreeningInput.class);
        verify(screener).screen(input.capture());
        assertThat(input.getValue().criteria()).containsExactly(new ScreeningInput.Criterion("Spring", 0.7, true));
    }

    @Test
    void withIdealMatchingButNoWeights_theScreenerFallsBackToTheAdvertsSkills() {
        when(vacancy.isIdealMatchingEnabled()).thenReturn(true);
        when(criteria.findAllByJobIdOrderByPositionAscNameAsc(jobId)).thenReturn(List.of());
        when(screener.screen(any())).thenReturn(scored(80));

        service.screen(id());

        ArgumentCaptor<ScreeningInput> input = ArgumentCaptor.forClass(ScreeningInput.class);
        verify(screener).screen(input.capture());
        assertThat(input.getValue().criteria()).hasSize(2);
    }

    @Test
    void anApplicationWithoutACv_isScreenedWithoutText() {
        Application noCv = new Application(jobId, UUID.randomUUID(), UUID.randomUUID(), null);
        ReflectionTestUtils.setField(noCv, "id", UUID.randomUUID());
        when(applications.findById(noCv.getId())).thenReturn(Optional.of(noCv));
        when(scores.findByApplicationId(noCv.getId())).thenReturn(Optional.empty());
        when(screener.screen(any())).thenReturn(scored(80));

        service.screen(noCv.getId());

        ArgumentCaptor<ScreeningInput> input = ArgumentCaptor.forClass(ScreeningInput.class);
        verify(screener).screen(input.capture());
        assertThat(input.getValue().hasCvText()).isFalse();
    }

    private static JobScreeningCriteria criterion(String name, BigDecimal weight, MatchingRequirement requirement) {
        JobScreeningCriteria criterion = mock(JobScreeningCriteria.class);
        when(criterion.getName()).thenReturn(name);
        when(criterion.getWeight()).thenReturn(weight);
        when(criterion.getRequirement()).thenReturn(requirement);
        return criterion;
    }

    // ------------------------------------------------------------------ failed

    @Test
    void aScreenerThatCannotScore_sendsTheApplicantToManualReview_withItsReason() {
        when(screener.screen(any())).thenThrow(new ScreeningUnavailableException("No CV text."));

        assertThat(service.screen(id())).isEqualTo(ApplicationScreeningService.Result.FAILED);

        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.MANUAL_REVIEW);
        ArgumentCaptor<ApplicationScore> saved = ArgumentCaptor.forClass(ApplicationScore.class);
        verify(scores).save(saved.capture());
        assertThat(saved.getValue().getFailureReason()).isEqualTo("No CV text.");
        verify(history).recordScreening(eq(application), eq(StageEventType.SCREENING_FAILED), isNull(),
                eq(ReviewStatus.PENDING_SCREENING), eq("No CV text."), anyMap());
    }

    @Test
    void anUnexpectedError_isRecordedWithoutItsMessage_whichCouldQuoteTheCv() {
        when(screener.screen(any())).thenThrow(new IllegalStateException("CV says: Jane Doe, 12 Main St"));

        assertThat(service.screen(id())).isEqualTo(ApplicationScreeningService.Result.FAILED);

        ArgumentCaptor<ApplicationScore> saved = ArgumentCaptor.forClass(ApplicationScore.class);
        verify(scores).save(saved.capture());
        assertThat(saved.getValue().getFailureReason()).isEqualTo("Screening failed unexpectedly.");
    }

    @Test
    void aFailureOnAnEarlierScoreRow_updatesThatRow() {
        ApplicationScore existing = ApplicationScore.createFailed(id(), application.getTenantId(), "earlier");
        when(scores.findByApplicationId(id())).thenReturn(Optional.of(existing));
        when(screener.screen(any())).thenThrow(new ScreeningUnavailableException("Still no text."));

        service.screen(id());

        verify(scores).save(existing);
        assertThat(existing.getFailureReason()).isEqualTo("Still no text.");
    }

    // ------------------------------------------------------------- thresholds

    @ParameterizedTest(name = "score {0} -> {1}")
    @CsvSource({
            "69, REJECTED",
            "70, MANUAL_REVIEW",
            "79, MANUAL_REVIEW",
            "80, AUTO_ADVANCED"
    })
    void scoresAtTheThresholdBoundaries_takeTheRightDecision(int score, ReviewStatus expected) {
        when(screener.screen(any())).thenReturn(scored(score));

        assertThat(service.screen(id())).isEqualTo(ApplicationScreeningService.Result.SCORED);

        assertThat(application.getReviewStatus()).isEqualTo(expected);
        assertThat(application.getCurrentStageId()).isEqualTo(
                expected == ReviewStatus.AUTO_ADVANCED ? interviewStage : screeningStage);
    }

    @Test
    void aRejectedCandidate_isQueuedOneEmailNamingTheJobButNotTheScore() {
        when(vacancy.getTitle()).thenReturn("<b>Backend</b> & Co");
        when(candidateScreening.findApplicantSummaries(List.of(application.getCandidateId())))
                .thenReturn(Map.of(application.getCandidateId(),
                        new ApplicantSummary(application.getCandidateId(), "Kasun Perera", "kasun@mail.test")));
        when(screener.screen(any())).thenReturn(scored(69));

        service.screen(id());

        ArgumentCaptor<NotificationRequestedEvent> sent = ArgumentCaptor.forClass(NotificationRequestedEvent.class);
        verify(events).publishEvent(sent.capture());
        NotificationRequestedEvent event = sent.getValue();
        assertThat(event.type()).isEqualTo(NotificationType.APPLICATION_REJECTED);
        assertThat(event.recipient()).isEqualTo("kasun@mail.test");
        assertThat(event.recipientName()).isEqualTo("Kasun Perera");
        assertThat(event.jobTitle()).isEqualTo("<b>Backend</b> & Co");
        assertThat(event.tenantId()).isNull();
        assertThat(event.userId()).isNull();
        assertThat(event.isRecordable()).isFalse();
    }

    @Test
    void anApplicantWhoIsNotRejected_getsNoRejectionEmail() {
        when(screener.screen(any())).thenReturn(scored(70));
        service.screen(id());

        when(screener.screen(any())).thenReturn(scored(80));
        service.screen(id());

        verify(events, never()).publishEvent(any(NotificationRequestedEvent.class));
    }

    @Test
    void aWithdrawnApplication_isNeverChangedOrEmailed() {
        application.changeStatus(ApplicationStatus.WITHDRAWN, null, Instant.now());

        assertThat(service.screen(id())).isEqualTo(ApplicationScreeningService.Result.SKIPPED);

        verify(screener, never()).screen(any());
        verify(scores, never()).save(any());
        verify(history, never()).recordScreening(any(), any(), any(), any(), any(), anyMap());
        verify(events, never()).publishEvent(any(NotificationRequestedEvent.class));
        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.WITHDRAWN);
    }

    @Test
    void aWithdrawalDuringScreening_leavesTheApplicationUntouchedAndUnmailed() {
        // The application was active when prepared; it is withdrawn before the result is recorded.
        when(screener.screen(any())).thenAnswer(call -> {
            application.changeStatus(ApplicationStatus.WITHDRAWN, null, Instant.now());
            return scored(40);
        });

        assertThat(service.screen(id())).isEqualTo(ApplicationScreeningService.Result.SKIPPED);

        verify(scores, never()).save(any());
        verify(history, never()).recordScreening(any(), any(), any(), any(), any(), anyMap());
        verify(events, never()).publishEvent(any(NotificationRequestedEvent.class));
        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.WITHDRAWN);
    }

    @Test
    void aSecondScreeningOfARejectedApplication_doesNotSendAnotherEmail() {
        when(vacancy.getTitle()).thenReturn("Backend Engineer");
        when(candidateScreening.findApplicantSummaries(List.of(application.getCandidateId())))
                .thenReturn(Map.of(application.getCandidateId(),
                        new ApplicantSummary(application.getCandidateId(), "Kasun Perera", "kasun@mail.test")));
        when(screener.screen(any())).thenReturn(scored(50));

        service.screen(id());
        service.screen(id());

        verify(events, times(1)).publishEvent(any(NotificationRequestedEvent.class));
    }

    // ------------------------------------------------------------- collisions

    @Test
    void whenARecruiterActsAtTheSameMoment_theVerdictIsWrittenAgainOnce() {
        when(screener.screen(any())).thenReturn(scored(92));
        when(scores.save(any()))
                .thenThrow(new ObjectOptimisticLockingFailureException(Application.class, id()))
                .thenAnswer(call -> call.getArgument(0));

        assertThat(service.screen(id())).isEqualTo(ApplicationScreeningService.Result.SCORED);

        verify(scores, times(2)).save(any());
    }
}

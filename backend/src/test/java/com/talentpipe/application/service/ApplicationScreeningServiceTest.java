package com.talentpipe.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.entity.StageEventType;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.service.CandidateCvService;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.entity.JobVacancy;
import com.talentpipe.job.repository.JobVacancyRepository;
import com.talentpipe.matching.scoring.ApplicationMatchScoreRepository;
import com.talentpipe.matching.scoring.StoredApplicationScore;
import com.talentpipe.pipeline.entity.StageType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

class ApplicationScreeningServiceTest {

    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final JobVacancyRepository vacancies = mock(JobVacancyRepository.class);
    private final CandidateCvService cvService = mock(CandidateCvService.class);
    private final ApplicationMatchScoreRepository matchScores = mock(ApplicationMatchScoreRepository.class);
    private final ApplicationHistoryRecorder history = mock(ApplicationHistoryRecorder.class);
    private final StageScorecards scorecards = mock(StageScorecards.class);

    private final ApplicationScreeningService service = new ApplicationScreeningService(
            applications, vacancies, cvService, matchScores, history, scorecards);

    private UUID tenantId;
    private UUID jobId;
    private UUID cvId;
    private UUID screeningStageId;
    private UUID interviewStageId;
    private Application application;
    private JobVacancy vacancy;

    @BeforeEach
    void setUp() {
        tenantId = UUID.randomUUID();
        jobId = UUID.randomUUID();
        cvId = UUID.randomUUID();
        screeningStageId = UUID.randomUUID();
        interviewStageId = UUID.randomUUID();

        application = new Application(jobId, UUID.randomUUID(), tenantId, cvId);
        ReflectionTestUtils.setField(application, "id", UUID.randomUUID());
        when(applications.findByIdAndTenantId(application.getId(), tenantId)).thenReturn(Optional.of(application));

        vacancy = mock(JobVacancy.class);
        when(vacancy.getAutoThreshold()).thenReturn(80);
        when(vacancy.getManualThreshold()).thenReturn(70);
        when(vacancies.findById(jobId)).thenReturn(Optional.of(vacancy));

        JobStage screening = stage(screeningStageId);
        when(history.firstStageOfType(jobId, StageType.SCREENING)).thenReturn(Optional.of(screening));
        when(cvService.findExtractionStatuses(List.of(cvId))).thenReturn(Map.of(cvId, CvExtractionStatus.EXTRACTED));
    }

    @Test
    void unsupportedCv_movesToManualReview_neverScoredAsZero() {
        when(cvService.findExtractionStatuses(List.of(cvId)))
                .thenReturn(Map.of(cvId, CvExtractionStatus.EMPTY_OR_SCANNED));

        service.evaluate(application.getId(), tenantId);

        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.MANUAL_REVIEW);
        assertThat(application.getStatus()).isEqualTo(ApplicationStatus.IN_REVIEW);
        assertThat(application.getCurrentStageId()).isEqualTo(screeningStageId);
        verify(matchScores, never()).findByApplicationId(any(), any());
        verify(history).recordScreening(
                eq(application),
                eq(StageEventType.SCREENING_SKIPPED),
                any(),
                eq(ReviewStatus.PENDING_SCREENING),
                eq(ApplicationScreeningService.UNSUPPORTED_CV_REASON),
                eq(Map.of("reasonCode", "UNSUPPORTED_CV")));
    }

    @Test
    void scoreAtOrAboveAuto_withInterviewScorecard_advancesToInterview() {
        JobStage interview = stage(interviewStageId);
        when(history.firstStageOfType(jobId, StageType.INTERVIEW)).thenReturn(Optional.of(interview));
        when(scorecards.isDefinedFor(interview)).thenReturn(true);
        stubScore(80);

        service.evaluate(application.getId(), tenantId);

        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.AUTO_ADVANCED);
        assertThat(application.getStatus()).isEqualTo(ApplicationStatus.APPLIED);
        assertThat(application.getCurrentStageId()).isEqualTo(interviewStageId);
        verify(history).recordScreening(eq(application), eq(StageEventType.AI_SCREENED), any(),
                eq(ReviewStatus.PENDING_SCREENING), eq(null),
                eq(Map.of("score", 80, "autoThreshold", 80, "manualThreshold", 70)));
    }

    @Test
    void scoreAtOrAboveAuto_withoutInterviewStage_staysAtScreening() {
        when(history.firstStageOfType(jobId, StageType.INTERVIEW)).thenReturn(Optional.empty());
        stubScore(91);

        service.evaluate(application.getId(), tenantId);

        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.AUTO_ADVANCED);
        assertThat(application.getCurrentStageId()).isEqualTo(screeningStageId);
    }

    @Test
    @SuppressWarnings("unchecked")
    void scoreAtOrAboveAuto_withoutScorecard_holdsAtScreeningWithFlag() {
        JobStage interview = stage(interviewStageId);
        when(history.firstStageOfType(jobId, StageType.INTERVIEW)).thenReturn(Optional.of(interview));
        when(scorecards.isDefinedFor(interview)).thenReturn(false);
        stubScore(85);

        service.evaluate(application.getId(), tenantId);

        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.AUTO_ADVANCED);
        assertThat(application.getCurrentStageId()).isEqualTo(screeningStageId);
        ArgumentCaptor<Map<String, Object>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(history).recordScreening(eq(application), eq(StageEventType.AI_SCREENED), any(), any(), eq(null),
                metadata.capture());
        assertThat(metadata.getValue()).containsEntry("heldForScorecard", true);
    }

    @Test
    void scoreBetweenThresholds_sendsToManualReview() {
        stubScore(75);

        service.evaluate(application.getId(), tenantId);

        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.MANUAL_REVIEW);
        assertThat(application.getStatus()).isEqualTo(ApplicationStatus.IN_REVIEW);
        assertThat(application.getCurrentStageId()).isEqualTo(screeningStageId);
    }

    @Test
    void scoreBelowManualThreshold_autoRejects() {
        stubScore(69);

        service.evaluate(application.getId(), tenantId);

        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.AUTO_REJECTED);
        assertThat(application.getStatus()).isEqualTo(ApplicationStatus.REJECTED);
        assertThat(application.getCurrentStageId()).isEqualTo(screeningStageId);
    }

    @Test
    void alreadyDecidedApplication_isNeverOverwritten() {
        application.advanceToInterview(interviewStageId, UUID.randomUUID(), Instant.now());

        service.evaluate(application.getId(), tenantId);

        verify(applications, never()).saveAndFlush(any());
        verify(history, never()).recordScreening(any(), any(), any(), any(), any(), any());
    }

    @Test
    void missingScore_leavesApplicationPending() {
        when(matchScores.findByApplicationId(tenantId, application.getId())).thenReturn(Optional.empty());

        service.evaluate(application.getId(), tenantId);

        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.PENDING_SCREENING);
        verify(applications, never()).saveAndFlush(any());
    }

    private void stubScore(int finalScore) {
        when(matchScores.findByApplicationId(tenantId, application.getId()))
                .thenReturn(Optional.of(new StoredApplicationScore(
                        application.getId(), finalScore, finalScore, 0.85, "gemini-embedding-001",
                        List.of(), List.of(), Instant.now())));
    }

    private static JobStage stage(UUID id) {
        JobStage stage = mock(JobStage.class);
        when(stage.getId()).thenReturn(id);
        return stage;
    }
}

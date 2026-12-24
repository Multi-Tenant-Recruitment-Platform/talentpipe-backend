package com.talentpipe.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.application.dto.StageMoveRequest;
import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ApplicationStageEvent;
import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.entity.StageEventType;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.application.repository.ApplicationStageEventRepository;
import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.ConcurrentUpdateException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.common.exception.ScorecardRequiredException;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.repository.JobStageRepository;
import com.talentpipe.job.service.VacancyAccess;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.pipeline.entity.StageType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/** MRP-405: moving one applicant between pipeline stages, and every refusal around it. */
class ApplicantStageServiceTest {

    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final VacancyAccess vacancyAccess = mock(VacancyAccess.class);
    private final JobStageRepository stages = mock(JobStageRepository.class);
    private final StageScorecards scorecards = mock(StageScorecards.class);
    private final ApplicationStageEventRepository events = mock(ApplicationStageEventRepository.class);
    private final ApplicantStageService service =
            new ApplicantStageService(applications, vacancyAccess, stages, scorecards, events);

    private final UUID tenantId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID jobId = UUID.randomUUID();
    private final UUID screeningStage = UUID.randomUUID();
    private final UUID interviewStage = UUID.randomUUID();
    private final VacancyViewer viewer = new VacancyViewer(tenantId, userId, true);
    private Application application;
    private JobStage screening;
    private JobStage interview;

    @BeforeEach
    void anApplicationAtScreening() {
        application = new Application(jobId, UUID.randomUUID(), tenantId, null);
        ReflectionTestUtils.setField(application, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(application, "currentStageId", screeningStage);
        application.applyScreening(ReviewStatus.MANUAL_REVIEW, screeningStage);
        when(applications.findById(application.getId())).thenReturn(Optional.of(application));

        screening = stage(screeningStage, StageType.SCREENING);
        interview = stage(interviewStage, StageType.INTERVIEW);
        when(stages.findAllByJobIdOrderByPositionAsc(jobId)).thenReturn(List.of(screening, interview));
        when(scorecards.isDefinedFor(interview)).thenReturn(true);
    }

    private static JobStage stage(UUID id, StageType type) {
        JobStage stage = mock(JobStage.class);
        when(stage.getId()).thenReturn(id);
        when(stage.getStageType()).thenReturn(type);
        return stage;
    }

    private UUID id() {
        return application.getId();
    }

    @Test
    void movingToInterview_advancesTheReviewAndRecordsWhoDidIt() {
        service.move(viewer, userId, id(), new StageMoveRequest(interviewStage, 0L));

        assertThat(application.getCurrentStageId()).isEqualTo(interviewStage);
        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.ADVANCED_BY_RECRUITER);
        assertThat(application.getStatus()).isEqualTo(ApplicationStatus.SHORTLISTED);
        assertThat(application.getDecidedBy()).isEqualTo(userId);
        verify(applications).saveAndFlush(application);
        ArgumentCaptor<ApplicationStageEvent> event = ArgumentCaptor.forClass(ApplicationStageEvent.class);
        verify(events).save(event.capture());
        assertThat(event.getValue().getEventType()).isEqualTo(StageEventType.STAGE_CHANGED);
        assertThat(event.getValue().getFromStageId()).isEqualTo(screeningStage);
        assertThat(event.getValue().getToStageId()).isEqualTo(interviewStage);
        assertThat(event.getValue().getActorUserId()).isEqualTo(userId);
        assertThat(event.getValue().getFromReviewStatus()).isEqualTo(ReviewStatus.MANUAL_REVIEW);
        assertThat(event.getValue().getToReviewStatus()).isEqualTo(ReviewStatus.ADVANCED_BY_RECRUITER);
    }

    @Test
    void movingBackToScreening_changesOnlyTheStage() {
        application.moveTo(interviewStage, true, userId, Instant.now());
        UUID back = screeningStage;

        service.move(viewer, userId, id(), new StageMoveRequest(back, 0L));

        assertThat(application.getCurrentStageId()).isEqualTo(back);
        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.ADVANCED_BY_RECRUITER);
        verify(events).save(any());
    }

    @Test
    void movingToTheStageTheApplicantIsAlreadyOn_isANoOp() {
        service.move(viewer, userId, id(), new StageMoveRequest(screeningStage, 0L));

        verify(applications, never()).saveAndFlush(any());
        verify(events, never()).save(any());
    }

    @Test
    void anInterviewRoundWithoutAScorecard_refusesTheMoveWithItsStage() {
        when(scorecards.isDefinedFor(interview)).thenReturn(false);
        doThrow(new ScorecardRequiredException(interviewStage))
                .when(scorecards).requireDefinedBeforeEntering(interview);
        StageMoveRequest request = new StageMoveRequest(interviewStage, 0L);
        UUID applicationId = id();

        assertThatThrownBy(() -> service.move(viewer, userId, applicationId, request))
                .isInstanceOf(ScorecardRequiredException.class)
                .extracting(ex -> ((ScorecardRequiredException) ex).getStageId())
                .isEqualTo(interviewStage);

        assertThat(application.getCurrentStageId()).isEqualTo(screeningStage);
        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.MANUAL_REVIEW);
        verify(applications, never()).saveAndFlush(any());
        verify(events, never()).save(any());
    }

    @Test
    void aStaleVersion_isRefusedWithoutMoving() {
        StageMoveRequest request = new StageMoveRequest(interviewStage, 9L);
        UUID applicationId = id();

        assertThatThrownBy(() -> service.move(viewer, userId, applicationId, request))
                .isInstanceOf(ConcurrentUpdateException.class);
        assertThat(application.getCurrentStageId()).isEqualTo(screeningStage);
        verify(applications, never()).saveAndFlush(any());
    }

    @Test
    void aRejectedOrWithdrawnApplication_cannotMove() {
        application.changeStatus(ApplicationStatus.REJECTED, userId, Instant.now());
        StageMoveRequest request = new StageMoveRequest(interviewStage, 0L);
        UUID applicationId = id();

        assertThatThrownBy(() -> service.move(viewer, userId, applicationId, request))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Rejected or withdrawn");
        verify(applications, never()).saveAndFlush(any());
        verify(events, never()).save(any());
    }

    @Test
    void aStageFromAnotherVacancy_isNotFound() {
        StageMoveRequest request = new StageMoveRequest(UUID.randomUUID(), 0L);
        UUID applicationId = id();

        assertThatThrownBy(() -> service.move(viewer, userId, applicationId, request))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Stage not found");
    }

    @Test
    void anApplicationOutsideTheViewersScope_isNotFound() {
        when(vacancyAccess.require(viewer, jobId)).thenThrow(new ResourceNotFoundException("Vacancy not found"));
        StageMoveRequest request = new StageMoveRequest(interviewStage, 0L);
        UUID applicationId = id();

        assertThatThrownBy(() -> service.move(viewer, userId, applicationId, request))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Application not found");
    }

    @Test
    void anotherTenantsApplication_isNotFound() {
        Application foreign = new Application(jobId, UUID.randomUUID(), UUID.randomUUID(), null);
        ReflectionTestUtils.setField(foreign, "id", UUID.randomUUID());
        when(applications.findById(foreign.getId())).thenReturn(Optional.of(foreign));
        StageMoveRequest request = new StageMoveRequest(interviewStage, 0L);
        UUID foreignId = foreign.getId();

        assertThatThrownBy(() -> service.move(viewer, userId, foreignId, request))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Application not found");
        verify(vacancyAccess, never()).require(any(), any());
    }

    @Test
    void aHeldAutoAdvancedApplicant_movedPastScreening_isAdvancedByTheRecruiter() {
        Application held = new Application(jobId, UUID.randomUUID(), tenantId, null);
        ReflectionTestUtils.setField(held, "id", UUID.randomUUID());
        held.applyScreening(ReviewStatus.AUTO_ADVANCED, screeningStage);
        when(applications.findById(held.getId())).thenReturn(Optional.of(held));
        StageMoveRequest request = new StageMoveRequest(interviewStage, 0L);
        UUID heldId = held.getId();

        service.move(viewer, userId, heldId, request);

        assertThat(held.getCurrentStageId()).isEqualTo(interviewStage);
        assertThat(held.getReviewStatus()).isEqualTo(ReviewStatus.ADVANCED_BY_RECRUITER);
        assertThat(held.getStatus()).isEqualTo(ApplicationStatus.SHORTLISTED);
        assertThat(held.getDecidedBy()).isEqualTo(userId);
        assertThat(held.getDecidedAt()).isNotNull();
        ArgumentCaptor<ApplicationStageEvent> event = ArgumentCaptor.forClass(ApplicationStageEvent.class);
        verify(events).save(event.capture());
        assertThat(event.getValue().getFromReviewStatus()).isEqualTo(ReviewStatus.AUTO_ADVANCED);
        assertThat(event.getValue().getToReviewStatus()).isEqualTo(ReviewStatus.ADVANCED_BY_RECRUITER);
    }

    @Test
    void anOnboardMoveFromPendingScreening_advancesTheApplicant() {
        Application fresh = new Application(jobId, UUID.randomUUID(), tenantId, null);
        ReflectionTestUtils.setField(fresh, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(fresh, "currentStageId", screeningStage);
        when(applications.findById(fresh.getId())).thenReturn(Optional.of(fresh));
        UUID onboardId = UUID.randomUUID();
        JobStage onboard = stage(onboardId, StageType.ONBOARD);
        when(stages.findAllByJobIdOrderByPositionAsc(jobId)).thenReturn(List.of(screening, interview, onboard));

        service.move(viewer, userId, fresh.getId(), new StageMoveRequest(onboardId, 0L));

        assertThat(fresh.getCurrentStageId()).isEqualTo(onboardId);
        assertThat(fresh.getReviewStatus()).isEqualTo(ReviewStatus.ADVANCED_BY_RECRUITER);
        assertThat(fresh.getStatus()).isEqualTo(ApplicationStatus.SHORTLISTED);
        assertThat(fresh.getDecidedBy()).isEqualTo(userId);
    }
}

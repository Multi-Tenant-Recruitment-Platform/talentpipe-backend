package com.talentpipe.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.talentpipe.application.dto.BulkMoveRequest;
import com.talentpipe.application.dto.BulkMoveResponse;
import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ApplicationStageEvent;
import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.entity.StageEventType;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.application.repository.ApplicationStageEventRepository;
import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.common.exception.ScorecardRequiredException;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.repository.JobStageRepository;
import com.talentpipe.job.service.VacancyAccess;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.pipeline.entity.StageType;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/** Moving several applicants together: what refuses it, and what a move changes and records. */
class ApplicantBulkMoveServiceTest {

    private final VacancyAccess vacancyAccess = mock(VacancyAccess.class);
    private final JobStageRepository stages = mock(JobStageRepository.class);
    private final StageScorecards scorecards = mock(StageScorecards.class);
    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final ApplicationStageEventRepository events = mock(ApplicationStageEventRepository.class);
    private final ApplicantBulkMoveService service =
            new ApplicantBulkMoveService(vacancyAccess, stages, scorecards, applications, events);

    private final UUID tenantId = UUID.randomUUID();
    private final UUID jobId = UUID.randomUUID();
    private final UUID actor = UUID.randomUUID();
    private final VacancyViewer viewer = new VacancyViewer(tenantId, actor, true);
    private final JobStage screening = stage(StageType.SCREENING, 1);
    private final JobStage interview = stage(StageType.INTERVIEW, 2);

    @BeforeEach
    void aPipelineWhoseInterviewHasAScorecard() {
        when(stages.findAllByJobIdOrderByPositionAsc(jobId)).thenReturn(List.of(screening, interview));
        when(scorecards.isDefinedFor(interview)).thenReturn(true);
    }

    @Test
    void everyApplicantMoves_withOneHistoryEntryEach() {
        Application manual = applicant(ReviewStatus.MANUAL_REVIEW, screening);
        Application auto = applicant(ReviewStatus.AUTO_ADVANCED, screening);

        BulkMoveResponse result = move(interview, manual, auto);

        assertThat(result.movedIds()).containsExactly(manual.getId(), auto.getId());
        assertThat(result.alreadyInStageIds()).isEmpty();
        assertThat(List.of(manual, auto)).extracting(Application::getCurrentStageId)
                .containsOnly(interview.getId());
        assertThat(manual.getReviewStatus()).isEqualTo(ReviewStatus.ADVANCED_BY_RECRUITER);
        assertThat(manual.getStatus()).isEqualTo(ApplicationStatus.SHORTLISTED);
        assertThat(manual.getDecidedBy()).isEqualTo(actor);
        assertThat(auto.getReviewStatus()).isEqualTo(ReviewStatus.AUTO_ADVANCED);

        List<ApplicationStageEvent> history = savedHistory();
        assertThat(history).extracting(ApplicationStageEvent::getApplicationId)
                .containsExactly(manual.getId(), auto.getId());
        assertThat(history).allSatisfy(line -> {
            assertThat(line.getEventType()).isEqualTo(StageEventType.STAGE_CHANGED);
            assertThat(line.getFromStageId()).isEqualTo(screening.getId());
            assertThat(line.getToStageId()).isEqualTo(interview.getId());
            assertThat(line.getActorUserId()).isEqualTo(actor);
        });
    }

    @Test
    void someoneAlreadyInTheStage_isLeftAlone_andARepeatedIdCountsOnce() {
        Application there = applicant(ReviewStatus.AUTO_ADVANCED, interview);
        Application coming = applicant(ReviewStatus.MANUAL_REVIEW, screening);

        BulkMoveResponse result = move(interview, there, coming, coming);

        assertThat(result.movedIds()).containsExactly(coming.getId());
        assertThat(result.alreadyInStageIds()).containsExactly(there.getId());
        assertThat(savedHistory()).hasSize(1);
    }

    @Test
    void movingBackToScreening_changesTheStageAlone_andNeedsNoScorecard() {
        Application auto = applicant(ReviewStatus.AUTO_ADVANCED, interview);

        move(screening, auto);

        assertThat(auto.getCurrentStageId()).isEqualTo(screening.getId());
        assertThat(auto.getReviewStatus()).isEqualTo(ReviewStatus.AUTO_ADVANCED);
        verifyNoInteractions(scorecards);
    }

    @Test
    void withoutAScorecard_nobodyMovesToInterview() {
        when(scorecards.isDefinedFor(interview)).thenReturn(false);
        Application manual = applicant(ReviewStatus.MANUAL_REVIEW, screening);

        assertThatThrownBy(() -> move(interview, manual)).isInstanceOf(ScorecardRequiredException.class)
                .hasMessage("The scorecard for this interview has not been defined yet; please define it "
                        + "before advancing candidates to the interview stage.");
        assertNothingMoved(manual);
    }

    @Test
    void oneRejectedOrWithdrawnApplicant_stopsTheWholeMove() {
        for (ReviewStatus ended : List.of(ReviewStatus.REJECTED, ReviewStatus.WITHDRAWN)) {
            Application fine = applicant(ReviewStatus.MANUAL_REVIEW, screening);

            assertThatThrownBy(() -> move(interview, fine, applicant(ended, screening)))
                    .isInstanceOf(BusinessRuleException.class).hasMessageStartingWith("Nobody was moved: 1 of");
            assertNothingMoved(fine);
        }
    }

    @Test
    void oneApplicationThatIsNotThisVacancys_stopsTheWholeMove() {
        Application fine = applicant(ReviewStatus.MANUAL_REVIEW, screening);
        BulkMoveRequest request = new BulkMoveRequest(interview.getId(), List.of(fine.getId(), UUID.randomUUID()));
        when(applications.findAllByIdInAndTenantIdAndJobIdOrderByIdAsc(Set.copyOf(request.applicationIds()),
                tenantId, jobId)).thenReturn(List.of(fine));

        assertThatThrownBy(() -> service.move(viewer, actor, jobId, request))
                .isInstanceOf(ResourceNotFoundException.class);
        assertNothingMoved(fine);
    }

    @Test
    void aStageOfAnotherVacancy_isNotFound() {
        assertThatThrownBy(() -> move(stage(StageType.SCREENING, 1), applicant(ReviewStatus.MANUAL_REVIEW, screening)))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Stage not found");
    }

    @Test
    void aVacancyTheViewerMayNotSee_isNotFound_beforeAnythingIsRead() {
        when(vacancyAccess.require(viewer, jobId)).thenThrow(new ResourceNotFoundException("Vacancy not found"));

        assertThatThrownBy(() -> move(interview, applicant(ReviewStatus.MANUAL_REVIEW, screening)))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(stages, events);
    }

    @Test
    void untilScorecardsCanBeDefined_noStageHasOne() {
        assertThat(new StageScorecards().isDefinedFor(interview)).isFalse();
    }

    // ---------------------------------------------------------------- helpers

    private BulkMoveResponse move(JobStage to, Application... selected) {
        List<UUID> ids = Arrays.stream(selected).map(Application::getId).toList();
        when(applications.findAllByIdInAndTenantIdAndJobIdOrderByIdAsc(Set.copyOf(ids), tenantId, jobId))
                .thenReturn(Arrays.stream(selected).distinct().toList());
        return service.move(viewer, actor, jobId, new BulkMoveRequest(to.getId(), ids));
    }

    private void assertNothingMoved(Application application) {
        assertThat(application.getCurrentStageId()).isEqualTo(screening.getId());
        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.MANUAL_REVIEW);
        verify(applications, never()).saveAllAndFlush(any());
        verifyNoInteractions(events);
    }

    @SuppressWarnings("unchecked")
    private List<ApplicationStageEvent> savedHistory() {
        ArgumentCaptor<List<ApplicationStageEvent>> saved = ArgumentCaptor.forClass(List.class);
        verify(events).saveAll(saved.capture());
        return saved.getValue();
    }

    private Application applicant(ReviewStatus reviewStatus, JobStage stage) {
        Application application = new Application(jobId, UUID.randomUUID(), tenantId, null);
        ReflectionTestUtils.setField(application, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(application, "reviewStatus", reviewStatus);
        ReflectionTestUtils.setField(application, "currentStageId", stage.getId());
        return application;
    }

    private JobStage stage(StageType type, int position) {
        JobStage stage = new JobStage(tenantId, jobId, position, type, type.name(), null);
        ReflectionTestUtils.setField(stage, "id", UUID.randomUUID());
        return stage;
    }
}

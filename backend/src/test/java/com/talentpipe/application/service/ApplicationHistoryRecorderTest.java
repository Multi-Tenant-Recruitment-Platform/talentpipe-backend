package com.talentpipe.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ApplicationStageEvent;
import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.entity.StageEventType;
import com.talentpipe.application.event.ApplicationStatusChangedEvent;
import com.talentpipe.application.event.ApplicationSubmittedEvent;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.application.repository.ApplicationStageEventRepository;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.repository.JobStageRepository;
import com.talentpipe.pipeline.entity.StageType;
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
import org.springframework.test.util.ReflectionTestUtils;

/** The history line each change to an application leaves. */
class ApplicationHistoryRecorderTest {

    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final ApplicationStageEventRepository events = mock(ApplicationStageEventRepository.class);
    private final JobStageRepository stages = mock(JobStageRepository.class);
    private final ApplicationHistoryRecorder recorder = new ApplicationHistoryRecorder(applications, events, stages);

    private final UUID jobId = UUID.randomUUID();
    private final UUID firstStage = UUID.randomUUID();
    private Application application;

    @BeforeEach
    void anApplication() {
        application = new Application(jobId, UUID.randomUUID(), UUID.randomUUID(), null);
        ReflectionTestUtils.setField(application, "id", UUID.randomUUID());
        when(applications.findById(application.getId())).thenReturn(Optional.of(application));
    }

    private static JobStage stage(UUID id, StageType type) {
        JobStage stage = mock(JobStage.class);
        when(stage.getId()).thenReturn(id);
        when(stage.getStageType()).thenReturn(type);
        return stage;
    }

    private ApplicationStageEvent savedLine() {
        ArgumentCaptor<ApplicationStageEvent> line = ArgumentCaptor.forClass(ApplicationStageEvent.class);
        verify(events).save(line.capture());
        return line.getValue();
    }

    @Test
    void aSubmission_startsAtTheFirstPostApplicationStage_andIsRecorded() {
        JobStage applied = stage(firstStage, StageType.POST_APPLICATION);
        JobStage screening = stage(UUID.randomUUID(), StageType.SCREENING);
        when(stages.findAllByJobIdOrderByPositionAsc(jobId)).thenReturn(List.of(screening, applied));

        recorder.onSubmitted(new ApplicationSubmittedEvent(application.getId(), application.getTenantId(), jobId));

        assertThat(application.getCurrentStageId()).isEqualTo(firstStage);
        ApplicationStageEvent line = savedLine();
        assertThat(line.getEventType()).isEqualTo(StageEventType.SUBMITTED);
        assertThat(line.getToStageId()).isEqualTo(firstStage);
        assertThat(line.getActorUserId()).isNull();
    }

    @Test
    void aSubmissionToAVacancyWithoutAPipeline_isStillRecorded() {
        when(stages.findAllByJobIdOrderByPositionAsc(jobId)).thenReturn(List.of());

        recorder.onSubmitted(new ApplicationSubmittedEvent(application.getId(), application.getTenantId(), jobId));

        assertThat(application.getCurrentStageId()).isNull();
        assertThat(savedLine().getEventType()).isEqualTo(StageEventType.SUBMITTED);
    }

    @ParameterizedTest
    @CsvSource({
            "REJECTED, REJECTED",
            "SHORTLISTED, SHORTLISTED",
            "WITHDRAWN, WITHDRAWN",
            "APPLIED, STATUS_CHANGED",
            "IN_REVIEW, STATUS_CHANGED"
    })
    void aStatusChange_isRecordedAsItsKindOfLine(ApplicationStatus status, StageEventType expected) {
        UUID actor = UUID.randomUUID();
        Instant at = Instant.parse("2026-12-01T10:00:00Z");

        recorder.onStatusChanged(new ApplicationStatusChangedEvent(application.getId(), firstStage,
                ReviewStatus.MANUAL_REVIEW, status, actor, at));

        ApplicationStageEvent line = savedLine();
        assertThat(line.getEventType()).isEqualTo(expected);
        assertThat(line.getFromStageId()).isEqualTo(firstStage);
        assertThat(line.getFromReviewStatus()).isEqualTo(ReviewStatus.MANUAL_REVIEW);
        assertThat(line.getActorUserId()).isEqualTo(actor);
        assertThat(line.getCreatedAt()).isEqualTo(at);
        assertThat(line.getMetadata()).containsEntry("status", status.name());
    }

    @Test
    void aScreening_isRecordedWithItsReasonAndDetails() {
        recorder.recordScreening(application, StageEventType.SCREENING_FAILED, null,
                ReviewStatus.PENDING_SCREENING, "No CV text.", Map.of("attempt", 1));

        ApplicationStageEvent line = savedLine();
        assertThat(line.getEventType()).isEqualTo(StageEventType.SCREENING_FAILED);
        assertThat(line.getReason()).isEqualTo("No CV text.");
        assertThat(line.getMetadata()).containsEntry("attempt", 1);
        assertThat(line.getApplicationId()).isEqualTo(application.getId());
        assertThat(line.getTenantId()).isEqualTo(application.getTenantId());
    }

    @Test
    void theFirstStageOfAType_isFoundInPipelineOrder() {
        UUID secondInterview = UUID.randomUUID();
        JobStage first = stage(firstStage, StageType.INTERVIEW);
        JobStage second = stage(secondInterview, StageType.INTERVIEW);
        when(stages.findAllByJobIdOrderByPositionAsc(jobId)).thenReturn(List.of(first, second));

        assertThat(recorder.firstStageOfType(jobId, StageType.INTERVIEW)).contains(first);
        assertThat(recorder.firstStageOfType(jobId, StageType.SCREENING)).isEmpty();
    }
}

package com.talentpipe.application.screening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.ai.dto.AiScreeningResponse;
import com.talentpipe.ai.dto.AiScreeningResponse.CriterionScore;
import com.talentpipe.application.entity.ApplicationScore;
import com.talentpipe.application.entity.ScreeningStatus;
import com.talentpipe.application.repository.ApplicationScoreRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ApplicationScoreRecorderTest {

    @Mock private ApplicationScoreRepository scoreRepository;

    private ApplicationScoreRecorder recorder;
    private UUID appId;
    private UUID tenantId;

    @BeforeEach
    void setUp() {
        recorder = new ApplicationScoreRecorder(scoreRepository);
        appId = UUID.randomUUID();
        tenantId = UUID.randomUUID();
    }

    @Test
    void insertsScoredRowWhenNoneExists_andUpdatesPendingRowWhenPresent() {
        AiScreeningResponse response = new AiScreeningResponse(
                87, "Strong Java profile", List.of("Java"), List.of(),
                List.of(new CriterionScore("Java", 90, "Solid experience")),
                "gemini-2.5-flash", "v1", false);

        when(scoreRepository.findByApplicationId(appId)).thenReturn(Optional.empty());
        recorder.recordSuccess(appId, tenantId, response);
        ArgumentCaptor<ApplicationScore> captor = ArgumentCaptor.forClass(ApplicationScore.class);
        verify(scoreRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ScreeningStatus.SCORED);
        assertThat(captor.getValue().getOverallScore()).isEqualTo(87);

        ApplicationScore existing = ApplicationScore.createPending(appId, tenantId);
        when(scoreRepository.findByApplicationId(appId)).thenReturn(Optional.of(existing));
        recorder.recordSuccess(appId, tenantId, response);
        assertThat(existing.getStatus()).isEqualTo(ScreeningStatus.SCORED);
        assertThat(existing.getOverallScore()).isEqualTo(87);

        AiScreeningResponse withoutCriteria = new AiScreeningResponse(
                75, "Good overall fit", List.of(), List.of(), null, "gemini-3.5-flash", "v1", true);
        recorder.recordSuccess(appId, tenantId, withoutCriteria);
        assertThat(existing.getOverallScore()).isEqualTo(75);
        assertThat(existing.getCriterionScores()).isEmpty();
    }

    @Test
    void recordsFailuresByUpdatingPendingRowOrInsertingNewFailedRow() {
        ApplicationScore existing = ApplicationScore.createPending(appId, tenantId);
        when(scoreRepository.findByApplicationId(appId)).thenReturn(Optional.of(existing));

        recorder.recordFailure(appId, tenantId, "AI timeout");

        assertThat(existing.getStatus()).isEqualTo(ScreeningStatus.SCORING_FAILED);
        assertThat(existing.getFailureReason()).isEqualTo("AI timeout");
        verify(scoreRepository, never()).save(any());

        when(scoreRepository.findByApplicationId(appId)).thenReturn(Optional.empty());
        recorder.recordFailure(appId, tenantId, "No CV");
        ArgumentCaptor<ApplicationScore> captor = ArgumentCaptor.forClass(ApplicationScore.class);
        verify(scoreRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(ScreeningStatus.SCORING_FAILED);
    }
}

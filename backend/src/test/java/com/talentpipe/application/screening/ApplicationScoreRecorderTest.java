package com.talentpipe.application.screening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.talentpipe.ai.dto.AiScreeningResponse;
import com.talentpipe.application.entity.CriterionScore;
import com.talentpipe.application.entity.ScreeningResult;
import com.talentpipe.application.service.ApplicationScreeningService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** A rescore is recorded by the same service as a first screening; this only translates the AI's answer. */
class ApplicationScoreRecorderTest {

    private final ApplicationScreeningService screening = mock(ApplicationScreeningService.class);
    private final ApplicationScoreRecorder recorder = new ApplicationScoreRecorder(screening);
    private final UUID appId = UUID.randomUUID();

    private ScreeningResult recorded(AiScreeningResponse response) {
        recorder.recordSuccess(appId, response);
        ArgumentCaptor<ScreeningResult> result = ArgumentCaptor.forClass(ScreeningResult.class);
        verify(screening).recordResult(eq(appId), result.capture());
        return result.getValue();
    }

    @Test
    void aScore_isHandedOverWithItsCriteria() {
        ScreeningResult result = recorded(new AiScreeningResponse(
                87, "Strong Java profile", List.of("Java"), List.of(),
                List.of(new AiScreeningResponse.CriterionScore("Java", 90, "Solid experience")),
                "gemini-2.5-flash", "v1", false));

        assertThat(result.overallScore()).isEqualTo(87);
        assertThat(result.criterionScores())
                .containsExactly(new CriterionScore("Java", 90, "Solid experience"));
    }

    @Test
    void aScoreWithoutCriteria_hasNone() {
        ScreeningResult result = recorded(new AiScreeningResponse(
                75, "Good overall fit", List.of(), List.of(), null, "gemini-3.5-flash", "v1", true));

        assertThat(result.criterionScores()).isEmpty();
        assertThat(result.cached()).isTrue();
    }

    @Test
    void aFailure_isHandedOverWithItsReason() {
        recorder.recordFailure(appId, "AI timeout");

        verify(screening).recordFailure(appId, "AI timeout");
    }
}

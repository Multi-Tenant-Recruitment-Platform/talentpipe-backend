package com.talentpipe.application.screening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.talentpipe.ai.AiScreeningClient;
import com.talentpipe.ai.dto.AiScreeningRequest;
import com.talentpipe.ai.dto.AiScreeningRequest.CriterionWeight;
import com.talentpipe.ai.dto.AiScreeningResponse;
import com.talentpipe.application.screening.CvTextResolver.CvResolutionResult;
import com.talentpipe.application.screening.ScreeningContextLoader.ScreeningContext;
import com.talentpipe.candidate.dto.CandidateCvSnapshot;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.extraction.CvExtractionRecorder.CvFile;
import com.talentpipe.job.dto.ScreeningJobContext;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class ApplicationScreeningOrchestratorTest {

    private static final String SECRET_CV = "SENSITIVE_CV_LINE Kasun Perera kasun@secret.test +94771234567";

    @Mock private ScreeningContextLoader contextLoader;
    @Mock private CvTextResolver cvTextResolver;
    @Mock private AiScreeningClient aiScreeningClient;
    @Mock private ApplicationScoreRecorder scoreRecorder;

    private ApplicationScreeningOrchestrator orchestrator;
    private UUID appId;
    private UUID tenantId;
    private ScreeningContext context;

    @BeforeEach
    void setUp() {
        orchestrator = new ApplicationScreeningOrchestrator(
                contextLoader, cvTextResolver, aiScreeningClient, scoreRecorder);
        appId = UUID.randomUUID();
        tenantId = UUID.randomUUID();
        ScreeningJobContext job = new ScreeningJobContext(
                UUID.randomUUID(), "Formatted JD", List.of(new CriterionWeight("Java", 1.0)), true);
        CandidateCvSnapshot cv = new CandidateCvSnapshot(
                CvExtractionStatus.EXTRACTED, SECRET_CV, new CvFile("key", "cv.pdf", "application/pdf"));
        context = new ScreeningContext(appId, tenantId, UUID.randomUUID(), job, cv);
    }

    @Test
    void exitsEarlyWhenContextIsMissing() {
        when(contextLoader.load(appId)).thenReturn(Optional.empty());

        orchestrator.screen(appId, false);

        verifyNoInteractions(cvTextResolver, aiScreeningClient, scoreRecorder);
    }

    @Test
    void recordsFailureWithoutCallingAiWhenCvUnavailable() {
        when(contextLoader.load(appId)).thenReturn(Optional.of(context));
        when(cvTextResolver.resolveText(context)).thenReturn(new CvResolutionResult.Unavailable("No CV"));

        orchestrator.screen(appId, false);

        verify(scoreRecorder).recordFailure(appId, tenantId, "No CV");
        verifyNoInteractions(aiScreeningClient);
    }

    @Test
    void screensSuccessfullyAndSkipsSaveIfWithdrawnMidFlight() {
        AiScreeningResponse response = new AiScreeningResponse(
                91, "Match", List.of("Java"), List.of(), List.of(), "gemini-2.5-flash", "v1", true);
        when(contextLoader.load(appId)).thenReturn(Optional.of(context));
        when(cvTextResolver.resolveText(context)).thenReturn(new CvResolutionResult.Ready(SECRET_CV));
        when(aiScreeningClient.screen(new AiScreeningRequest(
                SECRET_CV, "Formatted JD", List.of(new CriterionWeight("Java", 1.0)), true, true)))
                .thenReturn(response);
        when(contextLoader.isWithdrawn(appId)).thenReturn(false).thenReturn(true);

        orchestrator.screen(appId, true);
        verify(scoreRecorder).recordSuccess(appId, tenantId, response);

        orchestrator.screen(appId, true);
        verify(scoreRecorder).recordSuccess(appId, tenantId, response);
    }

    @Test
    void recordsFailureWhenAiReturnsNull(CapturedOutput output) {
        stubReadyCv();
        when(aiScreeningClient.screen(any())).thenReturn(null);

        orchestrator.screen(appId, false);

        verify(scoreRecorder).recordFailure(eq(appId), eq(tenantId), contains("empty response"));
        assertNoPiiLogged(output);
    }

    @Test
    void recordsFailureOnHttpErrorWithoutLoggingCv(CapturedOutput output) {
        stubReadyCv();
        when(aiScreeningClient.screen(any()))
                .thenThrow(new HttpServerErrorException(HttpStatus.BAD_GATEWAY));

        orchestrator.screen(appId, false);

        verify(scoreRecorder).recordFailure(appId, tenantId, "AI screening service returned HTTP 502.");
        assertNoPiiLogged(output);
    }

    @Test
    void recordsFailureOnNetworkTimeoutWithoutLoggingCv(CapturedOutput output) {
        stubReadyCv();
        when(aiScreeningClient.screen(any())).thenThrow(new ResourceAccessException("timeout"));

        orchestrator.screen(appId, false);

        verify(scoreRecorder).recordFailure(appId, tenantId, "AI screening service unavailable.");
        assertNoPiiLogged(output);
    }

    @Test
    void recordsCorrelationIdOnUnexpectedRuntimeErrorWithoutLoggingCv(CapturedOutput output) {
        stubReadyCv();
        when(aiScreeningClient.screen(any())).thenThrow(new IllegalStateException("unexpected"));

        orchestrator.screen(appId, false);

        verify(scoreRecorder).recordFailure(eq(appId), eq(tenantId), contains("Unexpected screening error"));
        verify(scoreRecorder, never()).recordSuccess(any(), any(), any());
        assertNoPiiLogged(output);
    }

    private void stubReadyCv() {
        when(contextLoader.load(appId)).thenReturn(Optional.of(context));
        when(cvTextResolver.resolveText(context)).thenReturn(new CvResolutionResult.Ready(SECRET_CV));
    }

    private static void assertNoPiiLogged(CapturedOutput output) {
        assertThat(output).doesNotContain("SENSITIVE_CV_LINE").doesNotContain("kasun@secret.test");
    }
}

package com.talentpipe.application.screening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.ai.AiScreeningClient;
import com.talentpipe.ai.dto.AiScreeningRequest;
import com.talentpipe.ai.dto.AiScreeningResponse;
import com.talentpipe.application.entity.CriterionScore;
import com.talentpipe.application.entity.ScreeningResult;
import com.talentpipe.application.event.ApplicationSubmittedEvent;
import com.talentpipe.application.screening.CvTextResolver.CvResolutionResult;
import com.talentpipe.application.screening.ScreeningContextLoader.ScreeningContext;
import com.talentpipe.application.service.ApplicationScreeningService;
import com.talentpipe.job.dto.ScreeningJobContext;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.client.ResourceAccessException;

/** The parts around screening: the remote screener, the dispatcher, its pool and the dev backfill. */
class ScreeningPlumbingTest {

    private static ScreeningInput input(String cvText) {
        return new ScreeningInput(UUID.randomUUID(), cvText, "Build services",
                List.of(new ScreeningInput.Criterion("Java", 1, true)), true);
    }

    // ------------------------------------------------------- remote screener

    private final AiScreeningClient client = mock(AiScreeningClient.class);
    private final ScreeningContextLoader contexts = mock(ScreeningContextLoader.class);
    private final CvTextResolver cvTexts = mock(CvTextResolver.class);
    private final RemoteApplicationScreener remote = new RemoteApplicationScreener(contexts, cvTexts, client);

    /** An application whose vacancy formats as {@code description} and weighs Java at 0.6, Kafka at 0.4. */
    private ScreeningInput withContext(String description, boolean blindMode, CvResolutionResult cv) {
        ScreeningInput input = input("ignored: the context's CV text is sent");
        ScreeningContext context = new ScreeningContext(input.applicationId(), UUID.randomUUID(), UUID.randomUUID(),
                new ScreeningJobContext(UUID.randomUUID(), description, List.of(
                        new AiScreeningRequest.CriterionWeight("Java", 0.6),
                        new AiScreeningRequest.CriterionWeight("Kafka", 0.4)), blindMode),
                null);
        when(contexts.load(input.applicationId())).thenReturn(Optional.of(context));
        when(cvTexts.resolveText(context)).thenReturn(cv);
        return input;
    }

    private ScreeningInput withCv(String cvText) {
        return withContext("Required Skills:\n- Java", true, new CvResolutionResult.Ready(cvText));
    }

    @Test
    void theRemoteScreener_sendsTheResolvedCvTheFormattedAdvertAndTheWeights_andReadsTheVerdict() {
        when(client.screen(any())).thenReturn(new AiScreeningResponse(77, "Good", List.of("Java"), List.of(),
                List.of(new AiScreeningResponse.CriterionScore("Java", 80, "Years")), "gemini", "v2", true));

        ScreeningResult result = remote.screen(withCv("A Java developer"));

        ArgumentCaptor<AiScreeningRequest> sent = ArgumentCaptor.forClass(AiScreeningRequest.class);
        verify(client).screen(sent.capture());
        assertThat(sent.getValue().cvText()).isEqualTo("A Java developer");
        assertThat(sent.getValue().jobDescription()).isEqualTo("Required Skills:\n- Java");
        assertThat(sent.getValue().blindMode()).isTrue();
        assertThat(sent.getValue().bypassCache()).isFalse();
        assertThat(sent.getValue().criteriaWeights()).containsExactly(
                new AiScreeningRequest.CriterionWeight("Java", 0.6),
                new AiScreeningRequest.CriterionWeight("Kafka", 0.4));
        assertThat(result.overallScore()).isEqualTo(77);
        assertThat(result.criterionScores()).containsExactly(new CriterionScore("Java", 80, "Years"));
        assertThat(result.cached()).isTrue();
    }

    @Test
    void theRemoteScreener_acceptsAVerdictWithoutPerCriterionScores() {
        when(client.screen(any())).thenReturn(
                new AiScreeningResponse(60, "Ok", null, null, null, "gemini", "v2", false));

        assertThat(remote.screen(withCv("A Java developer")).criterionScores()).isEmpty();
    }

    @Test
    void withoutCvText_theRemoteScreenerDoesNotCallTheService_andKeepsTheReason() {
        ScreeningInput noCv = withContext("Build services", false,
                new CvResolutionResult.Unavailable("No CV attached to this application."));

        assertThatThrownBy(() -> remote.screen(noCv))
                .isInstanceOf(ScreeningUnavailableException.class)
                .hasMessage("No CV attached to this application.");
        verify(client, never()).screen(any());
    }

    @Test
    void anApplicationThatIsGone_isUnavailable_withoutCallingTheService() {
        ScreeningInput gone = input("A Java developer");
        when(contexts.load(gone.applicationId())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> remote.screen(gone)).isInstanceOf(ScreeningUnavailableException.class);
        verify(client, never()).screen(any());
    }

    @Test
    void anUnreachableService_isUnavailable_withoutQuotingTheError() {
        ScreeningInput withText = withCv("A Java developer");
        when(client.screen(any())).thenThrow(new ResourceAccessException("secret body"));

        assertThatThrownBy(() -> remote.screen(withText))
                .isInstanceOf(ScreeningUnavailableException.class)
                .hasMessageNotContaining("secret body");
    }

    @Test
    void anEmptyAnswer_isUnavailable() {
        ScreeningInput withText = withCv("A Java developer");
        when(client.screen(any())).thenReturn(null);

        assertThatThrownBy(() -> remote.screen(withText)).isInstanceOf(ScreeningUnavailableException.class);
    }

    // ------------------------------------------------------------ dispatcher

    private final ApplicationScreeningService screening = mock(ApplicationScreeningService.class);
    private final ScreeningDispatcher dispatcher = new ScreeningDispatcher(screening);

    @Test
    void aSubmission_isScreened() {
        UUID id = UUID.randomUUID();

        dispatcher.onSubmitted(new ApplicationSubmittedEvent(id, UUID.randomUUID(), UUID.randomUUID()));

        verify(screening).screen(id);
    }

    @Test
    void aScreeningThatThrows_doesNotEscapeThePool() {
        when(screening.screen(any())).thenThrow(new IllegalStateException("boom"));
        ApplicationSubmittedEvent submitted =
                new ApplicationSubmittedEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

        assertThatCode(() -> dispatcher.onSubmitted(submitted)).doesNotThrowAnyException();
    }

    // ------------------------------------------------------------------ pool

    @Test
    void thePool_isSmallAndBounded() {
        Executor executor = new ScreeningConfig().applicationScreeningExecutor();

        assertThat(executor).isInstanceOf(ThreadPoolTaskExecutor.class);
        ThreadPoolTaskExecutor pool = (ThreadPoolTaskExecutor) executor;
        assertThat(pool.getCorePoolSize()).isEqualTo(2);
        assertThat(pool.getMaxPoolSize()).isEqualTo(4);
        assertThat(pool.getQueueCapacity()).isEqualTo(200);
        assertThat(pool.getThreadNamePrefix()).isEqualTo("screening-");
        pool.shutdown();
    }

    // -------------------------------------------------------------- backfill

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PendingScreeningBackfill backfill = new PendingScreeningBackfill(jdbc, screening);

    @Test
    void theBackfill_screensEveryWaitingApplication_andCarriesOnPastAFailure() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        when(jdbc.queryForList(anyString(), eq(UUID.class))).thenReturn(List.of(first, second));
        when(screening.screen(first)).thenThrow(new IllegalStateException("boom"));
        when(screening.screen(second)).thenReturn(ApplicationScreeningService.Result.SCORED);

        backfill.run(mock(ApplicationArguments.class));

        verify(screening).screen(first);
        verify(screening).screen(second);
    }

    @Test
    void withNothingWaiting_theBackfillScreensNothing() {
        when(jdbc.queryForList(anyString(), eq(UUID.class))).thenReturn(List.of());

        backfill.run(mock(ApplicationArguments.class));

        verify(screening, times(0)).screen(any());
    }

    // ------------------------------------------------------------ exception

    @Test
    void anUnavailableScreening_keepsItsCause() {
        RuntimeException cause = new RuntimeException("io");

        assertThat(new ScreeningUnavailableException("down", cause)).hasCause(cause).hasMessage("down");
    }
}

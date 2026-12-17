package com.talentpipe.application.screening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import com.talentpipe.application.event.ApplicationRescoreRequestedEvent;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class ScreeningEventListenerTest {

    @Mock private ApplicationScreeningOrchestrator orchestrator;

    @Test
    void dispatchesRescoreWithBypassCache() {
        ScreeningEventListener listener = new ScreeningEventListener(orchestrator);
        UUID appId = UUID.randomUUID();

        listener.onRescoreRequested(new ApplicationRescoreRequestedEvent(appId, UUID.randomUUID()));

        verify(orchestrator).screen(appId, true);
    }

    @Test
    void logsCorrelationIdWhenOrchestratorThrowsUnexpectedly(CapturedOutput output) {
        ScreeningEventListener listener = new ScreeningEventListener(orchestrator);
        UUID appId = UUID.randomUUID();
        doThrow(new IllegalStateException("boom")).when(orchestrator).screen(appId, true);

        assertThatCode(() -> listener.onRescoreRequested(new ApplicationRescoreRequestedEvent(appId, UUID.randomUUID())))
                .doesNotThrowAnyException();
        assertThat(output).contains("Async screening dispatch failed").contains("correlationId=").contains(appId.toString());
    }
}

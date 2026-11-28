package com.talentpipe.application.screening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import com.talentpipe.application.event.ApplicationRescoreRequestedEvent;
import com.talentpipe.application.event.ApplicationSubmittedEvent;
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
    void dispatchesSubmittedWithoutBypassingCache_andRescoreWithBypassCache() {
        ScreeningEventListener listener = new ScreeningEventListener(orchestrator);
        UUID appId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();

        listener.onSubmitted(new ApplicationSubmittedEvent(appId, tenantId));
        listener.onRescoreRequested(new ApplicationRescoreRequestedEvent(appId, tenantId));

        verify(orchestrator).screen(appId, false);
        verify(orchestrator).screen(appId, true);
    }

    @Test
    void logsCorrelationIdWhenOrchestratorThrowsUnexpectedly(CapturedOutput output) {
        ScreeningEventListener listener = new ScreeningEventListener(orchestrator);
        UUID appId = UUID.randomUUID();
        doThrow(new IllegalStateException("boom")).when(orchestrator).screen(appId, false);

        assertThatCode(() -> listener.onSubmitted(new ApplicationSubmittedEvent(appId, UUID.randomUUID())))
                .doesNotThrowAnyException();
        assertThat(output).contains("Async screening dispatch failed").contains("correlationId=").contains(appId.toString());
    }
}

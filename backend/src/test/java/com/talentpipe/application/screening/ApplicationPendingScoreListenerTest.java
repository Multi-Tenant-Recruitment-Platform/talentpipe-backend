package com.talentpipe.application.screening;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.application.entity.ApplicationScore;
import com.talentpipe.application.entity.ScreeningStatus;
import com.talentpipe.application.event.ApplicationSubmittedEvent;
import com.talentpipe.application.repository.ApplicationScoreRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ApplicationPendingScoreListenerTest {

    @Mock private ApplicationScoreRepository scoreRepository;

    @Test
    void createsPendingScoreWhenMissing() {
        ApplicationPendingScoreListener listener = new ApplicationPendingScoreListener(scoreRepository);
        UUID appId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        when(scoreRepository.findByApplicationId(appId)).thenReturn(Optional.empty());

        listener.onSubmitted(new ApplicationSubmittedEvent(appId, tenantId));

        ArgumentCaptor<ApplicationScore> captor = ArgumentCaptor.forClass(ApplicationScore.class);
        verify(scoreRepository).save(captor.capture());
        assertThat(captor.getValue().getApplicationId()).isEqualTo(appId);
        assertThat(captor.getValue().getTenantId()).isEqualTo(tenantId);
        assertThat(captor.getValue().getStatus()).isEqualTo(ScreeningStatus.PENDING);
    }

    @Test
    void skipsInsertWhenScoreAlreadyExists() {
        ApplicationPendingScoreListener listener = new ApplicationPendingScoreListener(scoreRepository);
        UUID appId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        when(scoreRepository.findByApplicationId(appId))
                .thenReturn(Optional.of(ApplicationScore.createPending(appId, tenantId)));

        listener.onSubmitted(new ApplicationSubmittedEvent(appId, tenantId));

        verify(scoreRepository, never()).save(any());
    }
}

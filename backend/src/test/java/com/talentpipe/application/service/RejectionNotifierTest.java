package com.talentpipe.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.application.entity.Application;
import com.talentpipe.candidate.entity.Candidate;
import com.talentpipe.candidate.repository.CandidateRepository;
import com.talentpipe.notification.entity.NotificationType;
import com.talentpipe.notification.event.NotificationRequestedEvent;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

/** The one email a rejected candidate gets, whoever rejected them. */
class RejectionNotifierTest {

    private final CandidateRepository candidates = mock(CandidateRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final RejectionNotifier notifier = new RejectionNotifier(candidates, events, "https://app.test");
    private final Application application =
            new Application(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null);

    @Test
    void theEmail_namesTheJob_linksToTheApplications_andIsNotRecordedForTheCompany() {
        candidateWithEmail("kasun@mail.test");

        notifier.notifyRejected(application, "<b>Backend</b> & Co");

        ArgumentCaptor<NotificationRequestedEvent> sent = ArgumentCaptor.forClass(NotificationRequestedEvent.class);
        verify(events).publishEvent(sent.capture());
        NotificationRequestedEvent event = sent.getValue();
        assertThat(event.type()).isEqualTo(NotificationType.APPLICATION_REJECTED);
        assertThat(event.recipient()).isEqualTo("kasun@mail.test");
        assertThat(event.recipientName()).isEqualTo("Kasun Perera");
        assertThat(event.link()).isEqualTo("https://app.test/applications");
        assertThat(event.jobTitle()).isEqualTo("<b>Backend</b> & Co");
        assertThat(event.tenantId()).isNull();
        assertThat(event.userId()).isNull();
        assertThat(event.isRecordable()).isFalse();
    }

    @Test
    void aCandidateWithoutAnEmailAddress_isNotMailed() {
        candidateWithEmail(" ");

        notifier.notifyRejected(application, "Backend Engineer");

        verify(events, never()).publishEvent(any(NotificationRequestedEvent.class));
    }

    private void candidateWithEmail(String email) {
        Candidate candidate = mock(Candidate.class);
        when(candidate.getEmail()).thenReturn(email);
        when(candidate.getFullName()).thenReturn("Kasun Perera");
        when(candidates.findById(application.getCandidateId())).thenReturn(Optional.of(candidate));
    }
}

package com.talentpipe.application.service;

import com.talentpipe.application.entity.Application;
import com.talentpipe.candidate.repository.CandidateRepository;
import com.talentpipe.notification.entity.NotificationType;
import com.talentpipe.notification.event.NotificationRequestedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Tells a candidate their application was rejected (BR-3), whether the
 * screening or a recruiter decided. Call it inside the deciding transaction:
 * the mail leaves only once that commits.
 */
@Component
public class RejectionNotifier {

    private static final Logger log = LoggerFactory.getLogger(RejectionNotifier.class);

    private final CandidateRepository candidates;
    private final ApplicationEventPublisher events;
    private final String applicationsPage;

    public RejectionNotifier(CandidateRepository candidates, ApplicationEventPublisher events,
                             @Value("${talentpipe.app.base-url}") String baseUrl) {
        this.candidates = candidates;
        this.events = events;
        this.applicationsPage = baseUrl + "/applications";
    }

    public void notifyRejected(Application application, String jobTitle) {
        candidates.findById(application.getCandidateId())
                .filter(candidate -> candidate.getEmail() != null && !candidate.getEmail().isBlank())
                .ifPresentOrElse(candidate -> events.publishEvent(
                        NotificationRequestedEvent.forCandidate(NotificationType.APPLICATION_REJECTED,
                                candidate.getEmail(), applicationsPage, candidate.getFullName(), jobTitle)),
                        () -> log.warn("Rejected application {} has no candidate email; no rejection email was queued",
                                application.getId()));
    }
}

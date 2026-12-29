package com.talentpipe.candidate.service;

import com.talentpipe.candidate.entity.Candidate;
import com.talentpipe.candidate.repository.CandidateRepository;
import com.talentpipe.common.util.LockoutPolicy;
import com.talentpipe.notification.entity.NotificationType;
import com.talentpipe.notification.event.NotificationRequestedEvent;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Candidate counterpart of {@link com.talentpipe.auth.service.LoginAttemptService},
 * locked via {@code PESSIMISTIC_WRITE} so concurrent guesses cannot bypass lockout.
 */
@Service
public class CandidateLoginAttemptService {

    private static final Logger log = LoggerFactory.getLogger(CandidateLoginAttemptService.class);

    private final CandidateRepository candidateRepository;
    private final ApplicationEventPublisher events;

    @Autowired
    public CandidateLoginAttemptService(CandidateRepository candidateRepository,
                                        ApplicationEventPublisher events) {
        this.candidateRepository = candidateRepository;
        this.events = events;
    }

    public CandidateLoginAttemptService(CandidateRepository candidateRepository) {
        this(candidateRepository, null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(UUID candidateId) {
        candidateRepository.findByIdForUpdate(candidateId).ifPresent(candidate -> {
            if (candidate.registerFailedLogin(Instant.now())) {
                log.warn("Candidate {} locked for {} after {} failed login attempts",
                        candidateId, LockoutPolicy.LOCK_DURATION, LockoutPolicy.MAX_FAILED_ATTEMPTS);
                notifyLockout(candidate);
            }
        });
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSuccess(UUID candidateId) {
        candidateRepository.findByIdForUpdate(candidateId).ifPresent(Candidate::registerSuccessfulLogin);
    }

    private void notifyLockout(Candidate candidate) {
        if (events == null) {
            return;
        }
        String firstName = CandidateAuthService.toProfile(candidate).firstName();
        events.publishEvent(NotificationRequestedEvent.forCandidate(
                NotificationType.ACCOUNT_LOCKED,
                candidate.getEmail(),
                "",
                firstName));
    }
}

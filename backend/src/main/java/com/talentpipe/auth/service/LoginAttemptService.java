package com.talentpipe.auth.service;

import com.talentpipe.auth.entity.User;
import com.talentpipe.auth.repository.UserRepository;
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
 * Records login outcomes in {@code REQUIRES_NEW} transactions under a
 * pessimistic row lock so concurrent brute-force attempts cannot drop updates.
 */
@Service
public class LoginAttemptService {

    private static final Logger log = LoggerFactory.getLogger(LoginAttemptService.class);

    private final UserRepository userRepository;
    private final ApplicationEventPublisher events;

    @Autowired
    public LoginAttemptService(UserRepository userRepository, ApplicationEventPublisher events) {
        this.userRepository = userRepository;
        this.events = events;
    }

    public LoginAttemptService(UserRepository userRepository) {
        this(userRepository, null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(UUID userId) {
        userRepository.findByIdForUpdate(userId).ifPresent(user -> {
            if (user.registerFailedLogin(Instant.now())) {
                log.warn("User {} locked for {} after {} failed login attempts",
                        userId, LockoutPolicy.LOCK_DURATION, LockoutPolicy.MAX_FAILED_ATTEMPTS);
                notifyLockout(user);
            }
        });
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSuccess(UUID userId) {
        userRepository.findByIdForUpdate(userId).ifPresent(User::registerSuccessfulLogin);
    }

    private void notifyLockout(User user) {
        if (events == null || user.getTenantId() == null) {
            return;
        }
        events.publishEvent(NotificationRequestedEvent.forUser(
                NotificationType.ACCOUNT_LOCKED,
                user.getTenantId(),
                user.getId(),
                user.getEmail(),
                "",
                user.getFirstName()));
    }
}

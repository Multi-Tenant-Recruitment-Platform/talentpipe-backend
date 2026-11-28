package com.talentpipe.application.screening;

import com.talentpipe.application.entity.ApplicationScore;
import com.talentpipe.application.event.ApplicationSubmittedEvent;
import com.talentpipe.application.repository.ApplicationScoreRepository;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Persists the initial {@code PENDING} screening row inside the application
 * submission transaction so immediate recruiter reads reflect pending status
 * before the post-commit async worker begins.
 */
@Component
public class ApplicationPendingScoreListener {

    private final ApplicationScoreRepository scoreRepository;

    public ApplicationPendingScoreListener(ApplicationScoreRepository scoreRepository) {
        this.scoreRepository = scoreRepository;
    }

    @EventListener
    public void onSubmitted(ApplicationSubmittedEvent event) {
        if (scoreRepository.findByApplicationId(event.applicationId()).isEmpty()) {
            scoreRepository.save(ApplicationScore.createPending(event.applicationId(), event.tenantId()));
        }
    }
}

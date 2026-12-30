package com.talentpipe.application.service;

import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.candidate.dto.CvWarningResponse;
import com.talentpipe.candidate.event.CvExtractionCompletedEvent;
import com.talentpipe.matching.scoring.ApplicationMatchScoreUpdatedEvent;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Triggers automatic threshold screening after hybrid scores commit or when CV extraction settles
 * on an unreadable/scanned file. Optimistic-lock races with human decisions are contained cleanly
 * outside the transaction boundary.
 */
@Component
public class ApplicationScreeningListener {

    private static final Logger log = LoggerFactory.getLogger(ApplicationScreeningListener.class);

    private final ApplicationScreeningService screeningService;
    private final ApplicationRepository applications;

    public ApplicationScreeningListener(ApplicationScreeningService screeningService,
                                        ApplicationRepository applications) {
        this.screeningService = screeningService;
        this.applications = applications;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onMatchScoreUpdated(ApplicationMatchScoreUpdatedEvent event) {
        evaluateSafely(event.applicationId(), event.tenantId());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onCvExtractionCompleted(CvExtractionCompletedEvent event) {
        if (!CvWarningResponse.isUnsupported(event.status())) {
            return;
        }
        List<Application> pending =
                applications.findAllByCvIdAndReviewStatus(event.cvId(), ReviewStatus.PENDING_SCREENING);
        for (Application application : pending) {
            evaluateSafely(application.getId(), application.getTenantId());
        }
    }

    private void evaluateSafely(UUID applicationId, UUID tenantId) {
        try {
            screeningService.evaluate(applicationId, tenantId);
        } catch (ObjectOptimisticLockingFailureException ex) {
            log.info("Skipped auto-screening for application {} due to concurrent update", applicationId);
        } catch (RuntimeException ex) {
            log.warn("Skipped auto-screening for application {} ({})",
                    applicationId, ex.getClass().getSimpleName());
        }
    }
}

package com.talentpipe.application.service;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.event.CvExtractionCompletedEvent;
import com.talentpipe.matching.scoring.ApplicationMatchScoreUpdatedEvent;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

class ApplicationScreeningListenerTest {

    private final ApplicationScreeningService screeningService = mock(ApplicationScreeningService.class);
    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final ApplicationScreeningListener listener =
            new ApplicationScreeningListener(screeningService, applications);

    @Test
    void onMatchScoreUpdated_containsOptimisticLockRace() {
        UUID appId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        doThrow(new ObjectOptimisticLockingFailureException(Application.class, appId))
                .when(screeningService).evaluate(appId, tenantId);

        listener.onMatchScoreUpdated(new ApplicationMatchScoreUpdatedEvent(appId, tenantId));

        verify(screeningService).evaluate(appId, tenantId);
    }

    @Test
    void onCvExtractionCompleted_ignoresReadableStatus_andEvaluatesPendingForUnsupported() {
        UUID cvId = UUID.randomUUID();
        listener.onCvExtractionCompleted(new CvExtractionCompletedEvent(cvId, CvExtractionStatus.EXTRACTED));
        verify(applications, never()).findAllByCvIdAndReviewStatus(cvId, ReviewStatus.PENDING_SCREENING);

        UUID tenantId = UUID.randomUUID();
        Application pending = new Application(UUID.randomUUID(), UUID.randomUUID(), tenantId, cvId);
        UUID appId = UUID.randomUUID();
        ReflectionTestUtils.setField(pending, "id", appId);
        when(applications.findAllByCvIdAndReviewStatus(cvId, ReviewStatus.PENDING_SCREENING))
                .thenReturn(List.of(pending));

        listener.onCvExtractionCompleted(new CvExtractionCompletedEvent(cvId, CvExtractionStatus.FAILED));

        verify(screeningService).evaluate(appId, tenantId);
    }
}

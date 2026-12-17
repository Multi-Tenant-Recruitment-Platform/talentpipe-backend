package com.talentpipe.application.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** One line of an application's history. */
class ApplicationStageEventTest {

    private final Instant at = Instant.parse("2026-12-01T10:00:00Z");
    private Application application;

    @BeforeEach
    void aSavedApplication() {
        application = new Application(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null);
        ReflectionTestUtils.setField(application, "id", UUID.randomUUID());
    }

    @Test
    void aLine_capturesTheChange_withTheApplicationsNewStageAndStatus() {
        UUID from = UUID.randomUUID();
        UUID to = UUID.randomUUID();
        UUID actor = UUID.randomUUID();
        application.applyScreening(ReviewStatus.MANUAL_REVIEW, to);

        ApplicationStageEvent line = ApplicationStageEvent.of(application, StageEventType.AI_SCREENED, from,
                ReviewStatus.PENDING_SCREENING, actor, "why", Map.of("score", 71), at);

        assertThat(line.getId()).isNull();
        assertThat(line.getTenantId()).isEqualTo(application.getTenantId());
        assertThat(line.getApplicationId()).isEqualTo(application.getId());
        assertThat(line.getEventType()).isEqualTo(StageEventType.AI_SCREENED);
        assertThat(line.getFromStageId()).isEqualTo(from);
        assertThat(line.getToStageId()).isEqualTo(to);
        assertThat(line.getFromReviewStatus()).isEqualTo(ReviewStatus.PENDING_SCREENING);
        assertThat(line.getToReviewStatus()).isEqualTo(ReviewStatus.MANUAL_REVIEW);
        assertThat(line.getActorUserId()).isEqualTo(actor);
        assertThat(line.getReason()).isEqualTo("why");
        assertThat(line.getMetadata()).containsEntry("score", 71);
        assertThat(line.getCreatedAt()).isEqualTo(at);
    }

    @Test
    void anOverlongReason_isCut_andMissingDetailsAreEmpty() {
        ApplicationStageEvent line = ApplicationStageEvent.of(application, StageEventType.SCREENING_FAILED, null,
                null, null, "x".repeat(5000), null, at);

        assertThat(line.getReason()).hasSizeLessThan(5000).isNotEmpty();
        assertThat(line.getMetadata()).isEmpty();
    }

    @Test
    void theDetails_areACopy_thatCannotBeChangedAfterwards() {
        Map<String, Object> details = new HashMap<>();
        details.put("score", 50);
        ApplicationStageEvent line = ApplicationStageEvent.of(application, StageEventType.AI_SCREENED, null,
                null, null, null, details, at);
        details.put("score", 99);

        assertThat(line.getMetadata()).containsEntry("score", 50);
        assertThat(line.getReason()).isNull();
        Map<String, Object> shown = line.getMetadata();
        assertThatThrownBy(() -> shown.put("x", 1)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void anUnsavedApplication_cannotHaveHistory() {
        Application unsaved = new Application(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null);

        assertThatThrownBy(() -> ApplicationStageEvent.of(unsaved, StageEventType.SUBMITTED, null, null, null,
                null, Map.of(), at)).isInstanceOf(NullPointerException.class);
    }
}

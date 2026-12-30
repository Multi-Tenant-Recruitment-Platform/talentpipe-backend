package com.talentpipe.application.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.talentpipe.common.exception.BusinessRuleException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ApplicationOverrideDecisionTest {

    private static final Instant NOW = Instant.parse("2026-12-30T05:00:00Z");

    @ParameterizedTest
    @CsvSource({
            "AUTO_REJECTED, ADVANCED_BY_RECRUITER, SHORTLISTED",
            "AUTO_ADVANCED, REJECTED,              REJECTED",
            "AUTO_ADVANCED, MANUAL_REVIEW,         IN_REVIEW"
    })
    void overrideDecision_allowsLegalAutomatedTransitions(
            ReviewStatus from, ReviewStatus target, ApplicationStatus expectedAppStatus) {
        Application app = new Application(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null);
        app.applyScreening(from, UUID.randomUUID());
        UUID actor = UUID.randomUUID();
        UUID stage = UUID.randomUUID();

        app.overrideDecision(new DecisionOverrideCommand(target, stage, actor, "Strong portfolio", NOW));

        assertThat(app.getReviewStatus()).isEqualTo(target);
        assertThat(app.getStatus()).isEqualTo(expectedAppStatus);
        assertThat(app.getCurrentStageId()).isEqualTo(stage);
        assertThat(app.getDecidedBy()).isEqualTo(actor);
        assertThat(app.getDecidedAt()).isEqualTo(NOW);
    }

    @ParameterizedTest
    @CsvSource({
            "AUTO_REJECTED,     MANUAL_REVIEW",
            "AUTO_REJECTED,     REJECTED",
            "AUTO_REJECTED,     AUTO_ADVANCED",
            "AUTO_ADVANCED,     ADVANCED_BY_RECRUITER",
            "AUTO_ADVANCED,     AUTO_REJECTED",
            "MANUAL_REVIEW,     ADVANCED_BY_RECRUITER",
            "PENDING_SCREENING, REJECTED",
            "REJECTED,          ADVANCED_BY_RECRUITER",
            "WITHDRAWN,         ADVANCED_BY_RECRUITER"
    })
    void overrideDecision_refusesIllegalOrNonAutomatedTransitions(ReviewStatus from, ReviewStatus target) {
        Application app = new Application(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null);
        if (from != ReviewStatus.PENDING_SCREENING) {
            app.applyScreening(from, UUID.randomUUID());
        }
        DecisionOverrideCommand command =
                new DecisionOverrideCommand(target, UUID.randomUUID(), UUID.randomUUID(), "Override reason", NOW);

        assertThatThrownBy(() -> app.overrideDecision(command))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(app.getReviewStatus()).isEqualTo(from);
    }
}

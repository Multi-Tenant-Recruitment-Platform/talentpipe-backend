package com.talentpipe.application.entity;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ScreeningBandsTest {

    private final ScreeningBands bands = new ScreeningBands(80, 70, true);

    @ParameterizedTest
    @CsvSource({
            "100, AUTO_ADVANCED, AUTO_ADVANCED",
            "80,  AUTO_ADVANCED, AUTO_ADVANCED",
            "79,  MANUAL_REVIEW, MANUAL_REVIEW",
            "70,  MANUAL_REVIEW, MANUAL_REVIEW",
            "69,  AUTO_REJECTED, AUTO_REJECTED",
            "0,   AUTO_REJECTED, AUTO_REJECTED"
    })
    void outcomeOf_mapsBoundariesToDistinctReviewStatuses(
            int score, ScreeningOutcome expectedOutcome, ReviewStatus expectedReviewStatus) {
        ScreeningOutcome outcome = bands.outcomeOf(score);

        assertThat(outcome).isEqualTo(expectedOutcome);
        assertThat(outcome.reviewStatus()).isEqualTo(expectedReviewStatus);
    }
}

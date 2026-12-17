package com.talentpipe.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RecommendationBandTest {

    @ParameterizedTest
    @CsvSource(nullValues = "NULL", value = {
            "NULL, 80, 60, NULL",
            "85, NULL, NULL, NULL",
            "80, 80, 60, AUTO_SHORTLIST",
            "92, 80, 60, AUTO_SHORTLIST",
            "79, 80, 60, MANUAL_REVIEW",
            "60, 80, 60, MANUAL_REVIEW",
            "59, 80, 60, BELOW_THRESHOLD",
            "85, 80, NULL, AUTO_SHORTLIST",
            "70, 80, NULL, BELOW_THRESHOLD",
            "65, NULL, 60, MANUAL_REVIEW"
    })
    void resolvesExpectedBandFromThresholds(Integer score,
                                            Integer autoThreshold,
                                            Integer manualThreshold,
                                            RecommendationBand expected) {
        assertThat(RecommendationBand.resolve(score, autoThreshold, manualThreshold)).isEqualTo(expected);
    }
}

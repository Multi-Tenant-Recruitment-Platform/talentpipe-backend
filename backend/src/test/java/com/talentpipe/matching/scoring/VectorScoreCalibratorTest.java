package com.talentpipe.matching.scoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.talentpipe.matching.scoring.MatchCalibrationProperties.Bounds;
import com.talentpipe.matching.scoring.MatchCalibrationProperties.Weights;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class VectorScoreCalibratorTest {

    private final VectorScoreCalibrator calibrator =
            new VectorScoreCalibrator(MatchCalibrationProperties.defaults());

    @ParameterizedTest
    @CsvSource({
        "0.60, 0.0",
        "0.75, 0.0",
        "0.83, 0.5",
        "0.91, 1.0",
        "0.98, 1.0"
    })
    void calibrate_mapsGeminiBandLinearlyAndClamps(double rawCosine, double expected) {
        assertThat(calibrator.calibrate(rawCosine, "gemini-embedding-001"))
                .isCloseTo(expected, within(1e-9));
    }

    @Test
    void calibrate_fallsBackToIdentityClampForUnknownModel() {
        assertThat(calibrator.calibrate(0.62, "custom-model-v2")).isEqualTo(0.62);
        assertThat(calibrator.calibrate(-0.2, null)).isEqualTo(0.0);
        assertThat(calibrator.calibrate(1.4, "unknown")).isEqualTo(1.0);
    }

    @Test
    void calibrate_rejectsNonFiniteRawScore() {
        assertThatThrownBy(() -> calibrator.calibrate(Double.NaN, "gemini-embedding-001"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void properties_rejectInvalidBoundsAndWeights() {
        assertThatThrownBy(() -> new Bounds(0.90, 0.90))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Bounds(-0.1, 0.90))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Bounds(0.5, 1.2))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Weights(-0.1, 0.5, 0.5))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Weights(0.0, 0.0, 0.0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void calibrator_usesCustomModelBoundsWhenConfigured() {
        MatchCalibrationProperties props = new MatchCalibrationProperties(
                Map.of("other-embed-v1", new Bounds(0.40, 0.80)),
                new Weights(0.6, 0.3, 0.1));
        VectorScoreCalibrator custom = new VectorScoreCalibrator(props);

        assertThat(custom.calibrate(0.60, "other-embed-v1")).isCloseTo(0.5, within(1e-9));
    }

    @Test
    void formulaVersion_isDeterministicAndChangesWhenBoundsOrWeightsChange() {
        MatchCalibrationProperties base = MatchCalibrationProperties.defaults();
        MatchCalibrationProperties same = new MatchCalibrationProperties(
                Map.of("gemini-embedding-001", new Bounds(0.750, 0.910)),
                new Weights(0.550, 0.300, 0.150));
        MatchCalibrationProperties changedWeights = new MatchCalibrationProperties(
                base.bounds(),
                new Weights(0.60, 0.25, 0.15));
        MatchCalibrationProperties changedBounds = new MatchCalibrationProperties(
                Map.of("gemini-embedding-001", new Bounds(0.70, 0.90)),
                base.weights());

        assertThat(base.formulaVersion())
                .hasSize(64)
                .isEqualTo(same.formulaVersion())
                .isNotEqualTo(changedWeights.formulaVersion())
                .isNotEqualTo(changedBounds.formulaVersion());
    }
}

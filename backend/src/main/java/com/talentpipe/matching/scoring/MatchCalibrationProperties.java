package com.talentpipe.matching.scoring;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Calibration bounds (per {@code model_version}) and hybrid blend weights.
 */
@ConfigurationProperties(prefix = "talentpipe.matching.calibration")
public record MatchCalibrationProperties(Map<String, Bounds> bounds, Weights weights) {

    public static final String DEFAULT_MODEL = "gemini-embedding-001";
    public static final Bounds DEFAULT_GEMINI_BOUNDS = new Bounds(0.75, 0.91);
    public static final Weights DEFAULT_WEIGHTS = new Weights(0.55, 0.30, 0.15);

    public MatchCalibrationProperties {
        bounds = bounds == null || bounds.isEmpty()
                ? Map.of(DEFAULT_MODEL, DEFAULT_GEMINI_BOUNDS)
                : Map.copyOf(bounds);
        weights = weights == null ? DEFAULT_WEIGHTS : weights;
    }

    public static MatchCalibrationProperties defaults() {
        return new MatchCalibrationProperties(Map.of(DEFAULT_MODEL, DEFAULT_GEMINI_BOUNDS), DEFAULT_WEIGHTS);
    }

    public record Bounds(double floor, double ceiling) {

        public Bounds {
            if (!Double.isFinite(floor) || !Double.isFinite(ceiling)
                    || floor < 0.0 || ceiling > 1.0 || ceiling <= floor) {
                throw new IllegalArgumentException(
                        "Calibration bounds must satisfy 0.0 <= floor < ceiling <= 1.0");
            }
        }
    }

    public record Weights(double vector, double core, double preferred) {

        public Weights {
            if (!Double.isFinite(vector) || !Double.isFinite(core) || !Double.isFinite(preferred)
                    || vector < 0.0 || core < 0.0 || preferred < 0.0
                    || (vector + core + preferred) <= 0.0) {
                throw new IllegalArgumentException("Calibration weights must be non-negative with positive sum");
            }
        }
    }
}

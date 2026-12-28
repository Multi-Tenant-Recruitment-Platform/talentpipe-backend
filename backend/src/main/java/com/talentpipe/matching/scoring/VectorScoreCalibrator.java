package com.talentpipe.matching.scoring;

import com.talentpipe.matching.scoring.MatchCalibrationProperties.Bounds;
import org.springframework.stereotype.Component;

/**
 * Expands a model's useful cosine band onto {@code [0.0, 1.0]} without curving per applicant batch.
 */
@Component
public class VectorScoreCalibrator {

    private static final Bounds IDENTITY_BOUNDS = new Bounds(0.0, 1.0);

    private final MatchCalibrationProperties properties;

    public VectorScoreCalibrator(MatchCalibrationProperties properties) {
        this.properties = properties;
    }

    public double calibrate(double rawCosine, String modelVersion) {
        if (!Double.isFinite(rawCosine)) {
            throw new IllegalArgumentException("Raw cosine similarity must be finite");
        }
        Bounds bounds = modelVersion == null
                ? IDENTITY_BOUNDS
                : properties.bounds().getOrDefault(modelVersion, IDENTITY_BOUNDS);
        double scaled = (rawCosine - bounds.floor()) / (bounds.ceiling() - bounds.floor());
        return Math.max(0.0, Math.min(1.0, scaled));
    }
}

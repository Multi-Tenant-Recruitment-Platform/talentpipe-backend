package com.talentpipe.matching.scoring;

import com.talentpipe.matching.scoring.MatchCalibrationProperties.Weights;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.stereotype.Component;

/**
 * Facade blending calibrated vector similarity with deterministic skill coverage,
 * renormalizing weights cleanly whenever a skill bucket or CV text is absent.
 */
@Component
public class HybridMatchScorer {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final VectorScoreCalibrator calibrator;
    private final SkillCoverageScorer coverageScorer;
    private final MatchCalibrationProperties properties;
    private final Weights weights;

    public HybridMatchScorer(VectorScoreCalibrator calibrator,
                             SkillCoverageScorer coverageScorer,
                             MatchCalibrationProperties properties) {
        this.calibrator = calibrator;
        this.coverageScorer = coverageScorer;
        this.properties = properties;
        this.weights = properties.weights();
    }

    public String formulaVersion() {
        return properties.formulaVersion();
    }

    public HybridMatchResult score(double rawCosine,
                                   String modelVersion,
                                   String cvText,
                                   JobSkillProfile jobSkills) {
        double calibrated = calibrator.calibrate(rawCosine, modelVersion);
        SkillCoverageResult coverage = coverageScorer.evaluate(cvText, jobSkills);
        double blended = blend(calibrated, coverage);
        return new HybridMatchResult(
                rawCosine,
                calibrated,
                blended,
                toPercent(blended),
                toPercent(calibrated),
                coverage.matchedSkills(),
                coverage.missingSkills());
    }

    private double blend(double calibrated, SkillCoverageResult coverage) {
        double weightedSum = weights.vector() * calibrated;
        double activeWeight = weights.vector();
        if (coverage.coreCoverage() != null) {
            weightedSum += weights.core() * coverage.coreCoverage();
            activeWeight += weights.core();
        }
        if (coverage.preferredCoverage() != null) {
            weightedSum += weights.preferred() * coverage.preferredCoverage();
            activeWeight += weights.preferred();
        }
        return activeWeight <= 0.0 ? calibrated : Math.max(0.0, Math.min(1.0, weightedSum / activeWeight));
    }

    private static int toPercent(double ratio) {
        return BigDecimal.valueOf(ratio)
                .multiply(HUNDRED)
                .setScale(0, RoundingMode.HALF_UP)
                .intValueExact();
    }
}

package com.talentpipe.matching.scoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import org.junit.jupiter.api.Test;

class HybridMatchScorerTest {

    private static final String MODEL = "gemini-embedding-001";

    private final HybridMatchScorer scorer = new HybridMatchScorer(
            new VectorScoreCalibrator(MatchCalibrationProperties.defaults()),
            new SkillCoverageScorer(),
            MatchCalibrationProperties.defaults());

    @Test
    void score_blendsCalibratedVectorCoreAndPreferredWithHalfUpRounding() {
        JobSkillProfile job = new JobSkillProfile(
                List.of("Git", "Docker", "Linux"),
                List.of("AWS", "CI/CD"),
                List.of("Terraform", "Kubernetes"));

        HybridMatchResult nuwan = scorer.score(
                0.907, MODEL, "Git Docker Linux AWS CICD Terraform", job);
        HybridMatchResult ashan = scorer.score(
                0.800, MODEL, "Git Docker", job);

        assertThat(nuwan.rawSimilarity()).isCloseTo(0.907, within(1e-9));
        assertThat(nuwan.semanticMatch()).isEqualTo(98);
        assertThat(nuwan.finalScore()).isEqualTo(91);
        assertThat(nuwan.matchedSkills()).containsExactly("Git", "Docker", "Linux", "AWS", "CI/CD", "Terraform");
        assertThat(nuwan.missingSkills()).containsExactly("Kubernetes");

        assertThat(ashan.semanticMatch()).isEqualTo(31);
        assertThat(ashan.finalScore()).isEqualTo(29);
        assertThat(ashan.matchedSkills()).containsExactly("Git", "Docker");
        assertThat(ashan.missingSkills()).containsExactly("Linux", "AWS", "CI/CD", "Terraform", "Kubernetes");
    }

    @Test
    void score_renormalizesWeightsWhenPreferredSkillsAreEmpty() {
        JobSkillProfile coreOnly = new JobSkillProfile(List.of("Java", "Spring Boot"), List.of(), List.of());

        HybridMatchResult result = scorer.score(0.83, MODEL, "Java Spring Boot developer", coreOnly);

        // calibrated = 0.5, core = 1.0 -> (0.55*0.5 + 0.30*1.0) / 0.85 = 0.67647... -> 68
        assertThat(result.hybridScore()).isCloseTo(0.575 / 0.85, within(1e-9));
        assertThat(result.finalScore()).isEqualTo(68);
        assertThat(result.semanticMatch()).isEqualTo(50);
    }

    @Test
    void score_fallsBackToCalibratedVectorWhenCvTextOrSkillsAreMissing() {
        JobSkillProfile job = new JobSkillProfile(List.of("Java"), List.of(), List.of("Docker"));

        HybridMatchResult missingCvText = scorer.score(0.83, MODEL, null, job);
        HybridMatchResult noSkills = scorer.score(0.83, MODEL, "Java Docker", JobSkillProfile.empty());

        assertThat(missingCvText.finalScore()).isEqualTo(50);
        assertThat(missingCvText.semanticMatch()).isEqualTo(50);
        assertThat(missingCvText.matchedSkills()).isEmpty();
        assertThat(missingCvText.missingSkills()).isEmpty();
        assertThat(noSkills.finalScore()).isEqualTo(50);
    }

    @Test
    void score_roundsHalfUpDeterministically() {
        JobSkillProfile empty = JobSkillProfile.empty();

        // Unknown model uses linear [0, 1] -> 0.755 rounds to 76, 0.754 rounds to 75.
        assertThat(scorer.score(0.755, "linear-v1", "cv", empty).finalScore()).isEqualTo(76);
        assertThat(scorer.score(0.754, "linear-v1", "cv", empty).finalScore()).isEqualTo(75);
    }
}

package com.talentpipe.matching.scoring;

import java.util.List;

/**
 * Output of hybrid scoring combining calibrated vector similarity and exact skill coverage.
 */
public record HybridMatchResult(
        double rawSimilarity,
        double calibratedVector,
        double hybridScore,
        int finalScore,
        int semanticMatch,
        List<String> matchedSkills,
        List<String> missingSkills) {

    public HybridMatchResult {
        matchedSkills = matchedSkills == null ? List.of() : List.copyOf(matchedSkills);
        missingSkills = missingSkills == null ? List.of() : List.copyOf(missingSkills);
    }
}

package com.talentpipe.matching.scoring;

import java.util.List;

/**
 * Deterministic overlap between a CV and a job's Core and Preferred skill buckets.
 */
public record SkillCoverageResult(
        Double coreCoverage,
        Double preferredCoverage,
        List<String> matchedSkills,
        List<String> missingSkills) {

    public SkillCoverageResult {
        matchedSkills = matchedSkills == null ? List.of() : List.copyOf(matchedSkills);
        missingSkills = missingSkills == null ? List.of() : List.copyOf(missingSkills);
    }

    public static SkillCoverageResult unavailable() {
        return new SkillCoverageResult(null, null, List.of(), List.of());
    }
}

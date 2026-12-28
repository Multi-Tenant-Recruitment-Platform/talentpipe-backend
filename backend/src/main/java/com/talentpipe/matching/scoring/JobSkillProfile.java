package com.talentpipe.matching.scoring;

import java.util.List;

/**
 * Job skill buckets evaluated deterministically against extracted CV text.
 */
public record JobSkillProfile(
        List<String> requiredSkills,
        List<String> toolsAndTechnologies,
        List<String> preferredSkills) {

    public JobSkillProfile {
        requiredSkills = safeCopy(requiredSkills);
        toolsAndTechnologies = safeCopy(toolsAndTechnologies);
        preferredSkills = safeCopy(preferredSkills);
    }

    public static JobSkillProfile empty() {
        return new JobSkillProfile(List.of(), List.of(), List.of());
    }

    private static List<String> safeCopy(List<String> values) {
        return values == null ? List.of() : List.copyOf(values);
    }
}

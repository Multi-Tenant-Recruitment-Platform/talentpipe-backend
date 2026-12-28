package com.talentpipe.matching.scoring;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Computes exact whole-token skill and tool coverage against normalized CV text with zero LLM calls.
 */
@Component
public class SkillCoverageScorer {

    private static final String TOKEN_BEFORE = "(?<![a-z0-9+#])";
    private static final String TOKEN_AFTER = "(?![a-z0-9+#])";

    private final SkillAliasCatalog aliasCatalog;
    private final ConcurrentHashMap<String, Pattern> patternCache = new ConcurrentHashMap<>();

    public SkillCoverageScorer() {
        this.aliasCatalog = SkillAliasCatalog.defaultCatalog();
    }

    private SkillCoverageScorer(SkillAliasCatalog aliasCatalog) {
        this.aliasCatalog = Objects.requireNonNull(aliasCatalog, "aliasCatalog");
    }

    public static SkillCoverageScorer withCatalog(SkillAliasCatalog catalog) {
        return new SkillCoverageScorer(catalog);
    }

    public SkillCoverageResult evaluate(String cvText, JobSkillProfile jobSkills) {
        String normalizedCv = SkillTextNormalizer.normalize(cvText);
        if (normalizedCv.isEmpty() || jobSkills == null) {
            return SkillCoverageResult.unavailable();
        }
        Map<String, String> core = deduplicate(Set.of(), jobSkills.requiredSkills(), jobSkills.toolsAndTechnologies());
        Map<String, String> preferred = deduplicate(core.keySet(), jobSkills.preferredSkills());
        if (core.isEmpty() && preferred.isEmpty()) {
            return SkillCoverageResult.unavailable();
        }
        List<String> matched = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        Double coreRatio = scoreBucket(normalizedCv, core, matched, missing);
        Double preferredRatio = scoreBucket(normalizedCv, preferred, matched, missing);
        return new SkillCoverageResult(coreRatio, preferredRatio, matched, missing);
    }

    private Double scoreBucket(String normalizedCv,
                               Map<String, String> bucket,
                               List<String> matched,
                               List<String> missing) {
        if (bucket.isEmpty()) {
            return null;
        }
        int hits = 0;
        for (Map.Entry<String, String> entry : bucket.entrySet()) {
            if (matchesAnyAlias(normalizedCv, entry.getKey())) {
                matched.add(entry.getValue());
                hits++;
            } else {
                missing.add(entry.getValue());
            }
        }
        return (double) hits / bucket.size();
    }

    private boolean matchesAnyAlias(String normalizedCv, String normalizedSkill) {
        Set<String> aliases = aliasCatalog.aliasesOf(normalizedSkill);
        for (String alias : aliases) {
            Pattern pattern = patternCache.computeIfAbsent(alias, SkillCoverageScorer::compileTokenPattern);
            if (pattern.matcher(normalizedCv).find()) {
                return true;
            }
        }
        return false;
    }

    private static Pattern compileTokenPattern(String alias) {
        return Pattern.compile(TOKEN_BEFORE + Pattern.quote(alias) + TOKEN_AFTER);
    }

    @SafeVarargs
    private static Map<String, String> deduplicate(Set<String> excluded, List<String>... sources) {
        Map<String, String> result = new LinkedHashMap<>();
        for (List<String> source : sources) {
            addUnique(result, excluded, source);
        }
        return result;
    }

    private static void addUnique(Map<String, String> target, Set<String> excluded, List<String> source) {
        for (String raw : source) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String key = SkillTextNormalizer.normalize(raw);
            if (!key.isEmpty() && !excluded.contains(key)) {
                target.putIfAbsent(key, raw.trim());
            }
        }
    }
}

package com.talentpipe.matching.scoring;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Computes exact whole-token skill and tool coverage against normalized CV text with zero LLM calls.
 */
@Component
public class SkillCoverageScorer {

    private static final String TOKEN_BEFORE = "(?<![a-z0-9+#])";
    // Allow trailing digits so Java8 / Python3 / C++20 match their base skill names.
    private static final String TOKEN_AFTER = "(?![a-z+#])";

    private final SkillAliasCatalog aliasCatalog;
    private final ConcurrentHashMap<String, Pattern> patternCache = new ConcurrentHashMap<>();

    @Autowired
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
        Double coreRatio = scoreBucket(cvText, normalizedCv, core, matched, missing);
        Double preferredRatio = scoreBucket(cvText, normalizedCv, preferred, matched, missing);
        return new SkillCoverageResult(coreRatio, preferredRatio, matched, missing);
    }

    private Double scoreBucket(String rawCv,
                               String normalizedCv,
                               Map<String, String> bucket,
                               List<String> matched,
                               List<String> missing) {
        if (bucket.isEmpty()) {
            return null;
        }
        int hits = 0;
        for (Map.Entry<String, String> entry : bucket.entrySet()) {
            if (matchesAnyAlias(rawCv, normalizedCv, entry.getKey())) {
                matched.add(entry.getValue());
                hits++;
            } else {
                missing.add(entry.getValue());
            }
        }
        return (double) hits / bucket.size();
    }

    private boolean matchesAnyAlias(String rawCv, String normalizedCv, String canonicalSkill) {
        Set<String> aliases = aliasCatalog.aliasesOf(canonicalSkill);
        for (String alias : aliases) {
            Pattern caseSensitive = SkillContextGuard.caseSensitivePatternFor(alias);
            if (caseSensitive != null) {
                if (SkillContextGuard.findValidMatch(alias, caseSensitive, rawCv)) {
                    return true;
                }
                continue;
            }
            Pattern pattern = patternCache.computeIfAbsent(alias, SkillCoverageScorer::compileTokenPattern);
            if (SkillContextGuard.findValidMatch(alias, pattern, normalizedCv)) {
                return true;
            }
        }
        return false;
    }

    private static Pattern compileTokenPattern(String alias) {
        return Pattern.compile(TOKEN_BEFORE + Pattern.quote(alias) + TOKEN_AFTER);
    }

    @SafeVarargs
    private Map<String, String> deduplicate(Set<String> excluded, List<String>... sources) {
        Map<String, String> result = new LinkedHashMap<>();
        for (List<String> source : sources) {
            addUnique(result, excluded, source);
        }
        return result;
    }

    private void addUnique(Map<String, String> target, Set<String> excluded, List<String> source) {
        for (String raw : source) {
            String key = canonicalKeyOf(raw);
            if (key != null && !excluded.contains(key)) {
                target.putIfAbsent(key, raw.trim());
            }
        }
    }

    /** The catalog key for a job skill, or {@code null} when the entry is blank once normalized. */
    private String canonicalKeyOf(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = SkillTextNormalizer.normalize(raw);
        return normalized.isEmpty() ? null : aliasCatalog.canonicalKeyOf(normalized);
    }
}

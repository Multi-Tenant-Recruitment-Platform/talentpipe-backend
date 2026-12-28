package com.talentpipe.matching.scoring;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Immutable catalog mapping equivalent technical skill labels to one normalized alias set
 * so {@code Postgres} matches {@code PostgreSQL} and {@code K8s} matches {@code Kubernetes}.
 */
public final class SkillAliasCatalog {

    private static final Map<String, List<String>> DEFAULT_GROUPS = Map.ofEntries(
            Map.entry("postgresql", List.of("postgres", "psql")),
            Map.entry("kubernetes", List.of("k8s")),
            Map.entry("javascript", List.of("js")),
            Map.entry("typescript", List.of("ts")),
            Map.entry("next.js", List.of("nextjs")),
            Map.entry("node.js", List.of("nodejs")),
            Map.entry("react", List.of("reactjs", "react.js")),
            Map.entry("aws", List.of("amazon web services")),
            Map.entry("gcp", List.of("google cloud", "google cloud platform")),
            Map.entry("ci/cd", List.of("cicd", "ci cd", "continuous integration")),
            Map.entry("terraform", List.of("tf")),
            Map.entry("github actions", List.of("gha")),
            Map.entry("rest api", List.of("rest", "restful")));

    private final Map<String, Set<String>> aliasGroups;

    private SkillAliasCatalog(Map<String, Set<String>> aliasGroups) {
        this.aliasGroups = aliasGroups;
    }

    public static SkillAliasCatalog defaultCatalog() {
        return of(DEFAULT_GROUPS);
    }

    public static SkillAliasCatalog of(Map<String, List<String>> rawGroups) {
        Map<String, Set<String>> lookup = new HashMap<>();
        for (Map.Entry<String, List<String>> entry : rawGroups.entrySet()) {
            registerGroup(lookup, entry.getKey(), entry.getValue());
        }
        return new SkillAliasCatalog(lookup);
    }

    public Set<String> aliasesOf(String normalizedSkill) {
        return aliasGroups.getOrDefault(normalizedSkill, Set.of(normalizedSkill));
    }

    private static void registerGroup(Map<String, Set<String>> lookup, String primary, List<String> aliases) {
        Set<String> group = new LinkedHashSet<>();
        addNormalized(group, primary);
        if (aliases != null) {
            aliases.forEach(alias -> addNormalized(group, alias));
        }
        Set<String> immutable = Set.copyOf(group);
        for (String member : immutable) {
            lookup.put(member, immutable);
        }
    }

    private static void addNormalized(Set<String> group, String raw) {
        String normalized = SkillTextNormalizer.normalize(raw);
        if (!normalized.isEmpty()) {
            group.add(normalized);
        }
    }
}

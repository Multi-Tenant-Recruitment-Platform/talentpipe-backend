package com.talentpipe.matching.scoring;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Context-aware guard eliminating false positives for short ambiguous skill tokens
 * ({@code Node}, {@code Go}, {@code R}, {@code C}) while preserving genuine IT matches.
 */
final class SkillContextGuard {

    private static final Set<String> NODE_NON_JS_PRECEDING = Set.of(
            "kubernetes", "k8s", "worker", "cluster", "master", "control", "plane",
            "compute", "edge", "leaf", "root", "parent", "child", "tree", "graph",
            "linked", "list", "dom", "xml", "json", "network", "mesh", "swarm",
            "grid", "server", "host", "replica", "data");

    private static final Set<String> GO_NON_LANG_FOLLOWING = Set.of(
            "live", "getter", "getters", "to", "through", "ahead", "beyond",
            "back", "above", "out", "for", "with", "on", "into", "over");

    private static final Set<String> C_NON_LANG_PRECEDING = Set.of(
            "grade", "part", "section", "vitamin", "type", "option", "appendix", "usb", "class");

    private static final Set<String> C_NON_LANG_FOLLOWING = Set.of("level", "suite", "corp", "v");

    private static final Map<String, Pattern> CASE_SENSITIVE_PATTERNS = Map.of(
            "go", Pattern.compile("(?<![A-Za-z0-9+#])(?:Go|GO)(?![A-Za-z+#])"),
            "r", Pattern.compile("(?<![A-Za-z0-9+#&])R(?![A-Za-z+#&])"),
            "c", Pattern.compile("(?<![A-Za-z0-9+#&])C(?![A-Za-z0-9+#&])"));

    private SkillContextGuard() {
        // utility
    }

    static Pattern caseSensitivePatternFor(String alias) {
        return CASE_SENSITIVE_PATTERNS.get(alias);
    }

    static boolean findValidMatch(String alias, Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            if (isValidContext(alias, text, matcher.start(), matcher.end())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isValidContext(String alias, String text, int start, int end) {
        return switch (alias) {
            case "node" -> !NODE_NON_JS_PRECEDING.contains(previousWord(text, start));
            case "go" -> !GO_NON_LANG_FOLLOWING.contains(nextWord(text, end));
            case "r" -> !looksLikeInitial(text, start, end);
            case "c" -> isProgrammingLanguageC(text, start, end);
            default -> true;
        };
    }

    private static boolean isProgrammingLanguageC(String text, int start, int end) {
        if (looksLikeInitial(text, start, end)) {
            return false;
        }
        return !C_NON_LANG_PRECEDING.contains(previousWord(text, start))
                && !C_NON_LANG_FOLLOWING.contains(nextWord(text, end));
    }

    private static boolean looksLikeInitial(String text, int start, int end) {
        if (isFollowedByInitialDot(text, end)) {
            return true;
        }
        return isPrecededByInitialDot(text, start);
    }

    private static boolean isFollowedByInitialDot(String text, int end) {
        if (end >= text.length() || text.charAt(end) != '.') {
            return false;
        }
        int cursor = end + 1;
        if (cursor < text.length() && Character.isLetter(text.charAt(cursor))) {
            return true;
        }
        while (cursor < text.length() && text.charAt(cursor) == ' ') {
            cursor++;
        }
        return cursor < text.length() && Character.isUpperCase(text.charAt(cursor));
    }

    private static boolean isPrecededByInitialDot(String text, int start) {
        int cursor = start - 1;
        while (cursor >= 0 && text.charAt(cursor) == ' ') {
            cursor--;
        }
        return cursor >= 1 && text.charAt(cursor) == '.' && Character.isUpperCase(text.charAt(cursor - 1));
    }

    private static String previousWord(String text, int start) {
        int end = start - 1;
        while (end >= 0 && isSeparator(text.charAt(end))) {
            end--;
        }
        int begin = end;
        while (begin >= 0 && Character.isLetterOrDigit(text.charAt(begin))) {
            begin--;
        }
        return begin < end ? text.substring(begin + 1, end + 1).toLowerCase(Locale.ROOT) : "";
    }

    private static String nextWord(String text, int end) {
        int begin = end;
        while (begin < text.length() && isSeparator(text.charAt(begin))) {
            begin++;
        }
        int finish = begin;
        while (finish < text.length() && Character.isLetterOrDigit(text.charAt(finish))) {
            finish++;
        }
        return begin < finish ? text.substring(begin, finish).toLowerCase(Locale.ROOT) : "";
    }

    private static boolean isSeparator(char ch) {
        return ch == ' ' || ch == '\t' || ch == '-' || ch == '/';
    }
}

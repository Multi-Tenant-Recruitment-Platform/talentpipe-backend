package com.talentpipe.application.screening;

import com.talentpipe.application.dto.ScoredApplicationResponse;
import com.talentpipe.application.dto.ScoredApplicationResponse.ApplicantView;
import com.talentpipe.application.dto.ScoredApplicationResponse.ScreeningDetail;
import com.talentpipe.application.entity.CriterionScore;
import com.talentpipe.pipeline.entity.StageType;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Applies human-reviewer blind-mode anonymization on recruiter application
 * responses, hiding candidate identity, contact patterns, and university/school
 * identifiers until the application reaches the Onboard stage (BR-9).
 *
 * <p>Free text is masked by pattern, so an unusual school or a nickname can
 * slip through.</p>
 */
public final class BlindApplicationMasker {

    private BlindApplicationMasker() {
        // utility
    }

    private static final String REDACTED_NAME = "[REDACTED_NAME]";
    private static final String REDACTED_CONTACT = "[REDACTED_CONTACT]";
    private static final String REDACTED_INSTITUTION = "[REDACTED_INSTITUTION]";

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern URL_PATTERN =
            Pattern.compile("(?:https?://|www\\.)\\S+|\\b(?:linkedin\\.com|github\\.com)/\\S+",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern INTL_PHONE_PATTERN =
            Pattern.compile("\\+\\d{1,3}[\\s.-]?(?:\\(0\\)[\\s.-]?)?\\(?\\d{2,4}\\)?[\\s.-]?\\d{3,4}[\\s.-]?\\d{4}");
    private static final Pattern LOCAL_PHONE_PATTERN =
            Pattern.compile("(?:0\\d{2}|\\(\\d{3}\\))[\\s.-]?\\d{3}[\\s.-]?\\d{4}");
    private static final Pattern NIC_PATTERN =
            Pattern.compile("\\b(?:\\d{9}[vVxX]|(?:19|20)\\d{10})\\b");
    /** One word of a name. A full stop only belongs to it in "St." or an initial; elsewhere it ends the sentence. */
    private static final String NAME_WORD = "(?:(?:St|[A-Z])\\.|[A-Z][A-Za-z&'-]*)";
    private static final Pattern UNIVERSITY_OF_PATTERN =
            Pattern.compile("\\b(?i:University\\s+of)\\s+" + NAME_WORD + "(?:[ \\t]+" + NAME_WORD + "){0,4}");
    private static final Pattern INSTITUTION_SUFFIX_PATTERN =
            Pattern.compile("\\b(?:" + NAME_WORD + "[ \\t]+){1,4}(?i:University|Institute\\s+of\\s+Technology|Polytechnic|College|Academy)\\b");
    private static final Pattern KNOWN_INSTITUTION_ACRONYM =
            Pattern.compile("\\b(?:SLIIT|IIT|NSBM|NIBM|UCSC|UOM|UOK|UOP|OUSL|APIIT|KDU|ICBT|ACBT|CINEC|SLTC|MIT)\\b");

    /**
     * Masks identity, contact, and school details when blind mode applies and the
     * application has not yet reached the Onboard stage.
     */
    public static ScoredApplicationResponse present(ScoredApplicationResponse response, boolean blindModeActive,
                                                    StageType currentStageType) {
        if (!BlindMode.hidesIdentity(blindModeActive, currentStageType)) {
            return response;
        }
        String rawName = response.applicant().name();
        String rawEmail = response.applicant().email();
        ApplicantView maskedApplicant = new ApplicantView(
                response.applicant().id(),
                anonymousLabel(response.id()),
                null);
        ScreeningDetail maskedScreening = maskScreening(response.screening(), rawName, rawEmail);
        return new ScoredApplicationResponse(
                response.id(),
                response.jobId(),
                response.status(),
                response.appliedAt(),
                maskedApplicant,
                maskedScreening);
    }

    private static String anonymousLabel(UUID applicationId) {
        String tag = applicationId.toString().substring(0, 8).toUpperCase(Locale.ROOT);
        return "Anonymous Applicant #" + tag;
    }

    private static ScreeningDetail maskScreening(ScreeningDetail detail, String fullName, String email) {
        if (detail == null || detail.status() == null) {
            return detail;
        }
        return new ScreeningDetail(
                detail.status(),
                detail.overallScore(),
                detail.recommendationBand(),
                scrubText(detail.summary(), fullName, email),
                scrubList(detail.strengths(), fullName, email),
                scrubList(detail.gaps(), fullName, email),
                scrubCriteria(detail.criterionScores(), fullName, email),
                detail.modelVersion(),
                detail.promptVersion(),
                detail.cached(),
                detail.failureReason(),
                detail.scoredAt());
    }

    private static List<String> scrubList(List<String> items, String fullName, String email) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        return items.stream()
                .map(item -> scrubText(item, fullName, email))
                .toList();
    }

    private static List<CriterionScore> scrubCriteria(List<CriterionScore> items, String fullName, String email) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        return items.stream()
                .map(item -> new CriterionScore(
                        item.name(),
                        item.score(),
                        scrubText(item.rationale(), fullName, email)))
                .toList();
    }

    /** Free text with the candidate's name, contact details and schools masked. */
    public static String scrubText(String text, String fullName, String email) {
        if (text == null || text.isBlank()) {
            return text;
        }
        String sanitized = text;
        if (email != null && !email.isBlank()) {
            sanitized = sanitized.replaceAll("(?i)" + Pattern.quote(email.trim()), REDACTED_CONTACT);
        }
        sanitized = EMAIL_PATTERN.matcher(sanitized).replaceAll(REDACTED_CONTACT);
        sanitized = URL_PATTERN.matcher(sanitized).replaceAll(REDACTED_CONTACT);
        sanitized = NIC_PATTERN.matcher(sanitized).replaceAll(REDACTED_CONTACT);
        sanitized = INTL_PHONE_PATTERN.matcher(sanitized).replaceAll(REDACTED_CONTACT);
        sanitized = LOCAL_PHONE_PATTERN.matcher(sanitized).replaceAll(REDACTED_CONTACT);
        sanitized = UNIVERSITY_OF_PATTERN.matcher(sanitized).replaceAll(REDACTED_INSTITUTION);
        sanitized = INSTITUTION_SUFFIX_PATTERN.matcher(sanitized).replaceAll(REDACTED_INSTITUTION);
        sanitized = KNOWN_INSTITUTION_ACRONYM.matcher(sanitized).replaceAll(REDACTED_INSTITUTION);
        return scrubCandidateName(sanitized, fullName);
    }

    private static String scrubCandidateName(String text, String fullName) {
        if (fullName == null || fullName.isBlank()) {
            return text;
        }
        String sanitized = text.replaceAll("(?i)\\b" + Pattern.quote(fullName.trim()) + "\\b", REDACTED_NAME);
        for (String token : fullName.trim().split("\\s+")) {
            if (token.length() >= 3) {
                sanitized = sanitized.replaceAll("(?i)\\b" + Pattern.quote(token) + "\\b", REDACTED_NAME);
            }
        }
        return sanitized;
    }
}

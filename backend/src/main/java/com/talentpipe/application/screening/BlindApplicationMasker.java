package com.talentpipe.application.screening;

import java.util.regex.Pattern;

/**
 * Masks who a candidate is in free text a recruiter reads in blind mode, such
 * as the text of their CV: name, contact details, and university or school
 * (BR-9). {@link BlindMode} decides when it applies.
 *
 * <p>Text is masked by pattern, so an unusual school or a nickname can slip
 * through.</p>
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

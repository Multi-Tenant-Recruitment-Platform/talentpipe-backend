package com.talentpipe.job.service;

import com.talentpipe.job.dto.ScreeningProfileResponse;
import com.talentpipe.job.entity.VacancyContent;
import java.util.List;
import java.util.Objects;

/**
 * Formats vacancy specifications and screening profiles into deterministic,
 * length-bounded prompt text matching the Python AI service contract.
 */
final class JobDescriptionFormatter {

    static final int MIN_LENGTH = 20;
    static final int MAX_LENGTH = 15_000;
    private static final String DEFAULT_ROLE_PREFIX = "Position: ";

    private JobDescriptionFormatter() {
        // utility
    }

    /**
     * Builds the job description prompt string.
     *
     * <p>When ideal matching is enabled, weighted must-have/preferred skills,
     * accepted degrees, and nice-to-have certifications are emphasized; when it
     * is disabled, all unweighted {@link VacancyContent} requirements are sent so
     * the LLM still grades every job requirement without custom weights.</p>
     */
    static String format(ScreeningProfileResponse profile, VacancyContent content) {
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(content, "content");

        StringBuilder sb = new StringBuilder(1024);
        appendField(sb, "Role", profile.jobTitle());
        appendField(sb, "Department", content.department());
        appendField(sb, "Summary", profile.jobSummary());
        appendSection(sb, "Job Description", profile.jobDescription());
        appendListSection(sb, "Key Responsibilities", content.keyResponsibilities());
        appendRequirements(sb, profile, content);
        return normalizeBounds(sb.toString().trim(), profile.jobTitle());
    }

    private static void appendRequirements(StringBuilder sb,
                                           ScreeningProfileResponse profile,
                                           VacancyContent content) {
        if (profile.enabled()) {
            appendListSection(sb, "Must-Have Weighted Skills", profile.mustHave());
            appendListSection(sb, "Preferred Weighted Skills", profile.preferred());
        } else {
            appendListSection(sb, "Required Skills", content.requiredSkills());
            appendListSection(sb, "Preferred Skills", content.preferredSkills());
        }
        appendListSection(sb, "Tools and Technologies", profile.toolsAndTechnologies());
        if (profile.minimumExperienceYears() != null) {
            appendField(sb, "Minimum Experience (Years)", String.valueOf(profile.minimumExperienceYears()));
        }
        appendField(sb, "Education Level", profile.educationLevel());
        if (profile.enabled()) {
            appendListSection(sb, "Accepted Degree Types", profile.acceptedDegreeTypes());
            appendListSection(sb, "Nice-to-Have Certifications", profile.niceToHaveCertifications());
        } else {
            appendListSection(sb, "Certifications", content.certifications());
        }
        appendListSection(sb, "Language Requirements", content.languageRequirements());
        appendSection(sb, "Other Requirements", content.otherRequirements());
    }

    private static void appendField(StringBuilder sb, String label, String value) {
        if (value != null && !value.isBlank()) {
            sb.append(label).append(": ").append(value.trim()).append('\n');
        }
    }

    private static void appendSection(StringBuilder sb, String heading, String body) {
        if (body != null && !body.isBlank()) {
            sb.append('\n').append(heading).append(":\n").append(body.trim()).append('\n');
        }
    }

    private static void appendListSection(StringBuilder sb, String heading, List<String> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        boolean anyAdded = false;
        for (String item : items) {
            if (item != null && !item.isBlank()) {
                if (!anyAdded) {
                    sb.append('\n').append(heading).append(":\n");
                    anyAdded = true;
                }
                sb.append("- ").append(item.trim()).append('\n');
            }
        }
    }

    private static String normalizeBounds(String formatted, String fallbackTitle) {
        String result = formatted;
        if (result.length() < MIN_LENGTH) {
            String title = (fallbackTitle == null || fallbackTitle.isBlank())
                    ? "Open Recruitment Vacancy"
                    : fallbackTitle.trim();
            result = DEFAULT_ROLE_PREFIX + title + " — Role requirements overview";
        }
        if (result.length() <= MAX_LENGTH) {
            return result;
        }
        int end = Character.isHighSurrogate(result.charAt(MAX_LENGTH - 1))
                ? MAX_LENGTH - 1
                : MAX_LENGTH;
        return result.substring(0, end);
    }
}

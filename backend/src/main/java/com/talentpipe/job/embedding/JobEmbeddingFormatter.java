package com.talentpipe.job.embedding;

import com.talentpipe.ai.EmbeddingTextNormalizer;
import com.talentpipe.job.entity.VacancyContent;
import java.util.List;
import java.util.Objects;

/**
 * Builds deterministic canonical text from semantic vacancy fields only.
 *
 * <p>Operational settings (deadline, openings, salary, schedule, team assignments,
 * thresholds, feature flags, pipeline id, screening questions, and weighted criteria)
 * are deliberately excluded so editing them never triggers a redundant AI embedding call.</p>
 */
public final class JobEmbeddingFormatter {

    private JobEmbeddingFormatter() {
        // utility
    }

    public static String format(String industry, VacancyContent content) {
        Objects.requireNonNull(content, "content");
        StringBuilder builder = new StringBuilder(1024);
        appendField(builder, "Title", content.title());
        appendField(builder, "Department", content.department());
        appendField(builder, "Industry", industry);
        appendEnum(builder, "Employment Type", content.employmentType());
        appendEnum(builder, "Workplace Type", content.workplaceType());
        appendField(builder, "Location", content.location());
        appendField(builder, "Summary", content.jobSummary());
        appendField(builder, "Description", content.jobDescription());
        appendList(builder, "Responsibilities", content.keyResponsibilities());
        appendList(builder, "Required Skills", content.requiredSkills());
        appendList(builder, "Preferred Skills", content.preferredSkills());
        appendList(builder, "Tools and Technologies", content.toolsAndTechnologies());
        appendInteger(builder, "Minimum Experience Years", content.minimumExperienceYears());
        appendField(builder, "Education", content.education());
        appendList(builder, "Certifications", content.certifications());
        appendList(builder, "Languages", content.languageRequirements());
        appendField(builder, "Other Requirements", content.otherRequirements());
        return EmbeddingTextNormalizer.normalize(builder.toString());
    }

    private static void appendField(StringBuilder builder, String label, String value) {
        if (value != null && !value.isBlank()) {
            builder.append(label).append(": ").append(value.trim()).append('\n');
        }
    }

    private static void appendEnum(StringBuilder builder, String label, Enum<?> value) {
        if (value != null) {
            appendField(builder, label, value.name());
        }
    }

    private static void appendInteger(StringBuilder builder, String label, Integer value) {
        if (value != null) {
            appendField(builder, label, String.valueOf(value));
        }
    }

    private static void appendList(StringBuilder builder, String label, List<String> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        String joined = items.stream()
                .filter(item -> item != null && !item.isBlank())
                .map(String::trim)
                .reduce((left, right) -> left + ", " + right)
                .orElse("");
        appendField(builder, label, joined);
    }
}

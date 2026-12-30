package com.talentpipe.ai;

import java.util.List;

/**
 * Separate factual fields parsed from a CV. Every {@code toString()} omits PII and free text.
 */
public record StructuredCvFields(
        String fullName,
        String email,
        String phone,
        String location,
        String summary,
        Integer experienceYears,
        List<String> skills,
        List<ExperienceItem> experience,
        List<EducationItem> education,
        List<String> certifications,
        List<String> languages
) {

    public StructuredCvFields {
        skills = skills == null ? List.of() : List.copyOf(skills);
        experience = experience == null ? List.of() : List.copyOf(experience);
        education = education == null ? List.of() : List.copyOf(education);
        certifications = certifications == null ? List.of() : List.copyOf(certifications);
        languages = languages == null ? List.of() : List.copyOf(languages);
    }

    @Override
    public String toString() {
        return "StructuredCvFields[skills=" + skills.size()
                + ", experience=" + experience.size()
                + ", education=" + education.size()
                + ", certifications=" + certifications.size()
                + ", languages=" + languages.size() + "]";
    }

    public record ExperienceItem(
            String title,
            String company,
            String startDate,
            String endDate,
            String description
    ) {
        @Override
        public String toString() {
            return "ExperienceItem[present=" + (title != null || company != null) + "]";
        }
    }

    public record EducationItem(
            String degree,
            String fieldOfStudy,
            String institution,
            Integer graduationYear
    ) {
        @Override
        public String toString() {
            return "EducationItem[graduationYear=" + graduationYear + "]";
        }
    }
}

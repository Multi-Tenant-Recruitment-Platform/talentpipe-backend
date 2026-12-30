package com.talentpipe.ai.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.talentpipe.ai.StructuredCvFields;
import com.talentpipe.ai.StructuredCvFields.EducationItem;
import com.talentpipe.ai.StructuredCvFields.ExperienceItem;
import java.util.List;

/**
 * Wire response from Python {@code POST /api/v1/extract-details}.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record CvDetailsExtractionResponse(
        boolean emptyOrScanned,
        boolean detailsExtracted,
        String modelVersion,
        String fullName,
        String email,
        String phone,
        String location,
        String summary,
        Integer experienceYears,
        List<String> skills,
        List<ExperienceWire> experience,
        List<EducationWire> education,
        List<String> certifications,
        List<String> languages
) {

    public StructuredCvFields toStructuredFields() {
        List<ExperienceItem> mappedExperience = experience == null ? List.of()
                : experience.stream()
                        .map(item -> new ExperienceItem(
                                item.title(), item.company(), item.startDate(),
                                item.endDate(), item.description()))
                        .toList();
        List<EducationItem> mappedEducation = education == null ? List.of()
                : education.stream()
                        .map(item -> new EducationItem(
                                item.degree(), item.fieldOfStudy(), item.institution(),
                                item.graduationYear()))
                        .toList();
        return new StructuredCvFields(
                fullName, email, phone, location, summary, experienceYears,
                skills, mappedExperience, mappedEducation, certifications, languages);
    }

    @Override
    public String toString() {
        return "CvDetailsExtractionResponse[emptyOrScanned=" + emptyOrScanned
                + ", detailsExtracted=" + detailsExtracted
                + ", modelVersion=" + modelVersion + "]";
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ExperienceWire(
            String title,
            String company,
            String startDate,
            String endDate,
            String description
    ) {
        @Override
        public String toString() {
            return "ExperienceWire[present=" + (title != null || company != null) + "]";
        }
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record EducationWire(
            String degree,
            String fieldOfStudy,
            String institution,
            Integer graduationYear
    ) {
        @Override
        public String toString() {
            return "EducationWire[graduationYear=" + graduationYear + "]";
        }
    }
}

package com.talentpipe.candidate.dto;

import com.talentpipe.common.util.ValidPhone;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Request body allowing a candidate to correct structured details extracted from their active CV.
 * Blank scalars clear the field to {@code null}; lists replace the stored values.
 */
public record UpdateCandidateCvDetailsRequest(
        @NotNull(message = "Version is required to save CV details.")
        @PositiveOrZero(message = "Version must be zero or positive.")
        Long version,

        @Size(max = 200, message = "Keep full name to 200 characters or fewer.")
        String fullName,

        @Email(message = "Enter a valid email address.")
        @Size(max = 255, message = "Keep email to 255 characters or fewer.")
        String email,

        @ValidPhone(message = "Enter a valid phone number, like +94 77 123 4567.")
        @Size(max = 50, message = "Keep phone number to 50 characters or fewer.")
        String phone,

        @Size(max = 255, message = "Keep location to 255 characters or fewer.")
        String location,

        @Size(max = 2000, message = "Keep summary to 2,000 characters or fewer.")
        String summary,

        @Min(value = 0, message = "Experience years cannot be negative.")
        @Max(value = 70, message = "Enter 70 years of experience or fewer.")
        Integer experienceYears,

        @Size(max = 100, message = "List at most 100 skills.")
        List<@Size(max = 120, message = "Keep each skill to 120 characters or fewer.") String> skills,

        @Valid
        @Size(max = 30, message = "List at most 30 experience entries.")
        List<@NotNull(message = "Experience entry cannot be null.") @Valid ExperienceEntryRequest> experience,

        @Valid
        @Size(max = 20, message = "List at most 20 education entries.")
        List<@NotNull(message = "Education entry cannot be null.") @Valid EducationEntryRequest> education,

        @Size(max = 50, message = "List at most 50 certifications.")
        List<@Size(max = 150, message = "Keep each certification to 150 characters or fewer.") String> certifications,

        @Size(max = 30, message = "List at most 30 languages.")
        List<@Size(max = 80, message = "Keep each language to 80 characters or fewer.") String> languages
) {

    public record ExperienceEntryRequest(
            @Size(max = 200, message = "Keep job title to 200 characters or fewer.")
            String title,
            @Size(max = 200, message = "Keep company name to 200 characters or fewer.")
            String company,
            @Size(max = 40, message = "Keep start date to 40 characters or fewer.")
            String startDate,
            @Size(max = 40, message = "Keep end date to 40 characters or fewer.")
            String endDate,
            @Size(max = 1500, message = "Keep description to 1,500 characters or fewer.")
            String description
    ) {
    }

    public record EducationEntryRequest(
            @Size(max = 200, message = "Keep degree to 200 characters or fewer.")
            String degree,
            @Size(max = 200, message = "Keep field of study to 200 characters or fewer.")
            String fieldOfStudy,
            @Size(max = 255, message = "Keep institution to 255 characters or fewer.")
            String institution,
            @Min(value = 1900, message = "Graduation year must be 1900 or later.")
            @Max(value = 2100, message = "Graduation year must be 2100 or earlier.")
            Integer graduationYear
    ) {
    }
}

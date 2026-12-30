package com.talentpipe.candidate.dto;

import com.talentpipe.ai.StructuredCvFields.EducationItem;
import com.talentpipe.ai.StructuredCvFields.ExperienceItem;
import com.talentpipe.candidate.entity.CvDetailsStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Structured CV details returned to the candidate profile and recruiter review panel.
 * Missing scalar fields are {@code null} and missing lists are {@code []} (UI renders "Not found").
 */
public record CandidateCvDetailsResponse(
        UUID cvId,
        CvDetailsStatus detailsStatus,
        boolean editedByCandidate,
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
        List<String> languages,
        Instant extractedAt,
        Instant candidateEditedAt,
        long version
) {

    public CandidateCvDetailsResponse {
        skills = skills == null ? List.of() : List.copyOf(skills);
        experience = experience == null ? List.of() : List.copyOf(experience);
        education = education == null ? List.of() : List.copyOf(education);
        certifications = certifications == null ? List.of() : List.copyOf(certifications);
        languages = languages == null ? List.of() : List.copyOf(languages);
    }
}

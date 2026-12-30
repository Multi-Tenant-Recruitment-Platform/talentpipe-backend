package com.talentpipe.candidate.mapper;

import com.talentpipe.ai.StructuredCvFields;
import com.talentpipe.ai.StructuredCvFields.EducationItem;
import com.talentpipe.ai.StructuredCvFields.ExperienceItem;
import com.talentpipe.candidate.dto.CandidateCvDetailsResponse;
import com.talentpipe.candidate.dto.UpdateCandidateCvDetailsRequest;
import com.talentpipe.candidate.dto.UpdateCandidateCvDetailsRequest.EducationEntryRequest;
import com.talentpipe.candidate.dto.UpdateCandidateCvDetailsRequest.ExperienceEntryRequest;
import com.talentpipe.candidate.entity.CandidateCvDetails;
import com.talentpipe.candidate.entity.CvDetailsStatus;
import com.talentpipe.common.util.HtmlSanitizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Maps, sanitizes, and blind-masks structured CV details across API boundaries.
 */
@Component
public class CandidateCvDetailsMapper {

    private final HtmlSanitizer htmlSanitizer;

    public CandidateCvDetailsMapper(HtmlSanitizer htmlSanitizer) {
        this.htmlSanitizer = htmlSanitizer;
    }

    public CandidateCvDetailsResponse toResponse(CandidateCvDetails entity) {
        StructuredCvFields fields = entity.toStructuredFields();
        return new CandidateCvDetailsResponse(
                entity.getCvId(),
                entity.getDetailsStatus(),
                entity.isEditedByCandidate(),
                fields.fullName(),
                fields.email(),
                fields.phone(),
                fields.location(),
                fields.summary(),
                fields.experienceYears(),
                fields.skills(),
                fields.experience(),
                fields.education(),
                fields.certifications(),
                fields.languages(),
                entity.getExtractedAt(),
                entity.getCandidateEditedAt(),
                entity.getVersion(),
                null);
    }

    public CandidateCvDetailsResponse pendingResponse(UUID cvId) {
        return new CandidateCvDetailsResponse(
                cvId, CvDetailsStatus.PENDING, false,
                null, null, null, null, null, null,
                List.of(), List.of(), List.of(), List.of(), List.of(),
                null, null, 0L, null);
    }

    /** Hides name, contact details, location, and university institutions while blind mode is active. */
    public CandidateCvDetailsResponse toMaskedView(CandidateCvDetailsResponse source) {
        if (source == null) {
            return null;
        }
        List<EducationItem> maskedEducation = source.education().stream()
                .map(item -> new EducationItem(item.degree(), item.fieldOfStudy(), null, item.graduationYear()))
                .toList();
        return new CandidateCvDetailsResponse(
                source.cvId(),
                source.detailsStatus(),
                source.editedByCandidate(),
                null,
                null,
                null,
                null,
                source.summary(),
                source.experienceYears(),
                source.skills(),
                source.experience(),
                maskedEducation,
                source.certifications(),
                source.languages(),
                source.extractedAt(),
                source.candidateEditedAt(),
                source.version(),
                source.warning());
    }

    public StructuredCvFields sanitizeRequest(UpdateCandidateCvDetailsRequest request) {
        return new StructuredCvFields(
                cleanNullable(request.fullName()),
                cleanEmail(request.email()),
                cleanNullable(request.phone()),
                cleanNullable(request.location()),
                cleanNullable(request.summary()),
                request.experienceYears(),
                cleanStringList(request.skills()),
                cleanExperience(request.experience()),
                cleanEducation(request.education()),
                cleanStringList(request.certifications()),
                cleanStringList(request.languages()));
    }

    private String cleanEmail(String rawEmail) {
        String cleaned = cleanNullable(rawEmail);
        return cleaned == null ? null : cleaned.toLowerCase(Locale.ROOT);
    }

    private String cleanNullable(String raw) {
        if (raw == null) {
            return null;
        }
        String sanitized = htmlSanitizer.sanitize(raw).trim();
        return sanitized.isEmpty() ? null : sanitized;
    }

    private List<String> cleanStringList(List<String> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        Set<String> seen = new LinkedHashSet<>();
        List<String> result = new ArrayList<>();
        for (String value : values) {
            String cleaned = cleanNullable(value);
            if (cleaned != null && seen.add(cleaned.toLowerCase(Locale.ROOT))) {
                result.add(cleaned);
            }
        }
        return List.copyOf(result);
    }

    private List<ExperienceItem> cleanExperience(List<ExperienceEntryRequest> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        return items.stream()
                .map(item -> new ExperienceItem(
                        cleanNullable(item.title()),
                        cleanNullable(item.company()),
                        cleanNullable(item.startDate()),
                        cleanNullable(item.endDate()),
                        cleanNullable(item.description())))
                .filter(item -> item.title() != null || item.company() != null || item.description() != null)
                .toList();
    }

    private List<EducationItem> cleanEducation(List<EducationEntryRequest> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        return items.stream()
                .map(item -> new EducationItem(
                        cleanNullable(item.degree()),
                        cleanNullable(item.fieldOfStudy()),
                        cleanNullable(item.institution()),
                        item.graduationYear()))
                .filter(item -> item.degree() != null || item.fieldOfStudy() != null || item.institution() != null)
                .toList();
    }
}

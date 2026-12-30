package com.talentpipe.candidate.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.talentpipe.ai.StructuredCvFields;
import com.talentpipe.ai.StructuredCvFields.EducationItem;
import com.talentpipe.candidate.dto.CandidateCvDetailsResponse;
import com.talentpipe.candidate.dto.UpdateCandidateCvDetailsRequest;
import com.talentpipe.candidate.dto.UpdateCandidateCvDetailsRequest.EducationEntryRequest;
import com.talentpipe.candidate.dto.UpdateCandidateCvDetailsRequest.ExperienceEntryRequest;
import com.talentpipe.candidate.entity.CandidateCv;
import com.talentpipe.candidate.entity.CandidateCvDetails;
import com.talentpipe.candidate.entity.CvDetailsStatus;
import com.talentpipe.candidate.mapper.CandidateCvDetailsMapper;
import com.talentpipe.candidate.repository.CandidateCvDetailsRepository;
import com.talentpipe.common.exception.ConcurrentUpdateException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.common.util.HtmlSanitizer;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CandidateCvDetailsServiceTest {

    @Mock
    private CandidateCvService cvService;

    @Mock
    private CandidateCvDetailsRepository detailsRepository;

    private CandidateCvDetailsMapper mapper;
    private CandidateCvDetailsService service;

    @BeforeEach
    void setUp() {
        mapper = new CandidateCvDetailsMapper(new HtmlSanitizer());
        service = new CandidateCvDetailsService(cvService, detailsRepository, mapper);
    }

    @Test
    void getActiveCvDetails_whenRowMissing_returnsPendingEmptyResponse() {
        UUID candidateId = UUID.randomUUID();
        UUID cvId = UUID.randomUUID();
        CandidateCv cv = activeCv(cvId);
        when(cvService.getActiveCv(candidateId)).thenReturn(Optional.of(cv));
        when(detailsRepository.findByCvIdAndCandidateId(cvId, candidateId)).thenReturn(Optional.empty());

        CandidateCvDetailsResponse response = service.getActiveCvDetails(candidateId);

        assertThat(response.cvId()).isEqualTo(cvId);
        assertThat(response.detailsStatus()).isEqualTo(CvDetailsStatus.PENDING);
        assertThat(response.fullName()).isNull();
        assertThat(response.skills()).isEmpty();
        assertThat(response.version()).isZero();
    }

    @Test
    void getActiveCvDetails_noActiveCv_throwsNotFound() {
        UUID candidateId = UUID.randomUUID();
        when(cvService.getActiveCv(candidateId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getActiveCvDetails(candidateId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void updateActiveCvDetails_sanitizesHtmlAndMarksEdited() {
        UUID candidateId = UUID.randomUUID();
        UUID cvId = UUID.randomUUID();
        CandidateCvDetails existing = CandidateCvDetails.pending(cvId, candidateId);
        existing.recordExtracted(new StructuredCvFields(
                "Old Name", null, null, null, null, 2,
                List.of("Java"), List.of(), List.of(), List.of(), List.of()), "gemini-2.5-flash", Instant.now());

        CandidateCv cv = activeCv(cvId);
        when(cvService.getActiveCv(candidateId)).thenReturn(Optional.of(cv));
        when(detailsRepository.findByCvIdAndCandidateId(cvId, candidateId)).thenReturn(Optional.of(existing));
        when(detailsRepository.saveAndFlush(any(CandidateCvDetails.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        UpdateCandidateCvDetailsRequest request = new UpdateCandidateCvDetailsRequest(
                0L,
                "<b>Kasun Silva</b>",
                "KASUN@Example.com",
                "   ",
                "Colombo",
                "<script>alert(1)</script>Backend dev",
                5,
                List.of("Java", "java", "Spring Boot", " "),
                List.of(new ExperienceEntryRequest("SWE", "Acme", "2022", "Present", "APIs")),
                List.of(new EducationEntryRequest("BSc", "CS", "University of Moratuwa", 2020)),
                List.of("AWS"),
                List.of("English"));

        CandidateCvDetailsResponse updated = service.updateActiveCvDetails(candidateId, request);

        assertThat(updated.editedByCandidate()).isTrue();
        assertThat(updated.fullName()).isEqualTo("Kasun Silva");
        assertThat(updated.email()).isEqualTo("kasun@example.com");
        assertThat(updated.phone()).isNull();
        assertThat(updated.summary()).isEqualTo("Backend dev");
        assertThat(updated.skills()).containsExactly("Java", "Spring Boot");
        assertThat(updated.education()).containsExactly(
                new EducationItem("BSc", "CS", "University of Moratuwa", 2020));
    }

    @Test
    void updateActiveCvDetails_staleVersion_throwsConflict() {
        UUID candidateId = UUID.randomUUID();
        UUID cvId = UUID.randomUUID();
        CandidateCvDetails existing = CandidateCvDetails.pending(cvId, candidateId);
        CandidateCv cv = activeCv(cvId);
        when(cvService.getActiveCv(candidateId)).thenReturn(Optional.of(cv));
        when(detailsRepository.findByCvIdAndCandidateId(cvId, candidateId)).thenReturn(Optional.of(existing));

        UpdateCandidateCvDetailsRequest request = new UpdateCandidateCvDetailsRequest(
                3L, "Name", null, null, null, null, null, null, null, null, null, null);

        assertThatThrownBy(() -> service.updateActiveCvDetails(candidateId, request))
                .isInstanceOf(ConcurrentUpdateException.class);
    }

    @Test
    void findMaskedDetailsForCv_hidesIdentityAndUniversityInstitution() {
        UUID candidateId = UUID.randomUUID();
        UUID cvId = UUID.randomUUID();
        CandidateCvDetails details = CandidateCvDetails.pending(cvId, candidateId);
        details.recordExtracted(new StructuredCvFields(
                "Kasun Silva", "kasun@example.com", "+94771234567", "Colombo", "Backend dev", 5,
                List.of("Java"), List.of(),
                List.of(new EducationItem("BSc", "CS", "University of Moratuwa", 2020)),
                List.of("AWS"), List.of("English")), "gemini-2.5-flash", Instant.now());
        when(detailsRepository.findByCvIdAndCandidateId(cvId, candidateId)).thenReturn(Optional.of(details));

        CandidateCvDetailsResponse masked = service.findMaskedDetailsForCv(cvId, candidateId).orElseThrow();

        assertThat(masked.fullName()).isNull();
        assertThat(masked.email()).isNull();
        assertThat(masked.phone()).isNull();
        assertThat(masked.location()).isNull();
        assertThat(masked.education().get(0).institution()).isNull();
        assertThat(masked.education().get(0).degree()).isEqualTo("BSc");
        assertThat(masked.skills()).containsExactly("Java");
    }

    private static CandidateCv activeCv(UUID cvId) {
        CandidateCv cv = mock(CandidateCv.class);
        when(cv.getId()).thenReturn(cvId);
        return cv;
    }
}

package com.talentpipe.candidate.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.talentpipe.ai.ExtractedCvResult;
import com.talentpipe.candidate.dto.ApplicantSummary;
import com.talentpipe.candidate.dto.CandidateCvSnapshot;
import com.talentpipe.candidate.entity.Candidate;
import com.talentpipe.candidate.entity.CandidateCv;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.extraction.CvExtractionRecorder;
import com.talentpipe.candidate.extraction.CvExtractionRecorder.CvFile;
import com.talentpipe.candidate.repository.CandidateCvRepository;
import com.talentpipe.candidate.repository.CandidateRepository;
import com.talentpipe.common.storage.FileStorageService;
import com.talentpipe.auth.entity.UserStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class CandidateScreeningFacadeTest {

    @Mock private CandidateCvRepository cvRepository;
    @Mock private CandidateRepository candidateRepository;
    @Mock private CvExtractionRecorder extractionRecorder;
    @Mock private FileStorageService storageService;

    private CandidateScreeningFacade facade;
    private UUID candidateId;
    private UUID cvId;

    @BeforeEach
    void setUp() {
        facade = new CandidateScreeningFacade(cvRepository, candidateRepository, extractionRecorder, storageService);
        candidateId = UUID.randomUUID();
        cvId = UUID.randomUUID();
    }

    @Test
    void findCvForScreening_returnsSnapshotEvenForArchivedCvOwnedByCandidate() {
        CandidateCv cv = new CandidateCv(candidateId, "resume.pdf", "key/1", "application/pdf", 120L, "hash", 1);
        cv.archive(Instant.now());
        cv.recordExtraction("Extracted text", false, Instant.now());
        when(cvRepository.findById(cvId)).thenReturn(Optional.of(cv));

        Optional<CandidateCvSnapshot> result = facade.findCvForScreening(cvId, candidateId);

        assertThat(result).isPresent();
        assertThat(result.get().status()).isEqualTo(CvExtractionStatus.EXTRACTED);
        assertThat(result.get().extractedText()).isEqualTo("Extracted text");
        assertThat(result.get().file()).isEqualTo(new CvFile("key/1", "resume.pdf", "application/pdf"));
    }

    @Test
    void findCvForScreening_rejectsWrongOwnerAndNullArgs() {
        CandidateCv foreign = new CandidateCv(UUID.randomUUID(), "a.pdf", "k", "application/pdf", 10L, "h", 1);
        when(cvRepository.findById(cvId)).thenReturn(Optional.of(foreign));

        assertThat(facade.findCvForScreening(cvId, candidateId)).isEmpty();
        assertThat(facade.findCvForScreening(null, candidateId)).isEmpty();
        assertThat(facade.findCvForScreening(cvId, null)).isEmpty();
        assertThat(facade.refreshCvSnapshot(null)).isEmpty();

        when(cvRepository.findById(cvId)).thenReturn(Optional.of(foreign));
        assertThat(facade.refreshCvSnapshot(cvId)).isPresent();
    }

    @Test
    void delegatesBackfillAndBatchApplicantLookupsCleanly() {
        ExtractedCvResult extracted = new ExtractedCvResult("text", 4, 1, false);
        when(storageService.load("key")).thenReturn(new byte[] {1, 2});
        Candidate candidate = new Candidate("a@b.com", "pw", "Kasun Silva", "200012345678", "Colombo", "+9477",
                UserStatus.ACTIVE);
        ReflectionTestUtils.setField(candidate, "id", candidateId);
        when(candidateRepository.findAllById(List.of(candidateId))).thenReturn(List.of(candidate));

        facade.prepareBackfillExtraction(cvId);
        facade.recordBackfilledExtraction(cvId, extracted);
        facade.recordBackfilledFailure(cvId);
        byte[] bytes = facade.loadCvBytes("key");
        Map<UUID, ApplicantSummary> summaries = facade.findApplicantSummaries(List.of(candidateId));
        Map<UUID, ApplicantSummary> empty = facade.findApplicantSummaries(List.of());
        Map<UUID, ApplicantSummary> nullIds = facade.findApplicantSummaries(null);

        verify(extractionRecorder).findFileToExtract(cvId);
        verify(extractionRecorder).recordExtracted(cvId, extracted);
        verify(extractionRecorder).recordUnreadable(cvId);
        assertThat(bytes).containsExactly(1, 2);
        assertThat(summaries).containsEntry(candidateId, new ApplicantSummary(candidateId, "Kasun Silva", "a@b.com"));
        assertThat(empty).isEmpty();
        assertThat(nullIds).isEmpty();
        verifyNoInteractions(cvRepository);
    }
}

package com.talentpipe.candidate.extraction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.ai.ExtractedCvDetailsResult;
import com.talentpipe.ai.StructuredCvFields;
import com.talentpipe.candidate.entity.CandidateCv;
import com.talentpipe.candidate.entity.CandidateCvDetails;
import com.talentpipe.candidate.entity.CvDetailsStatus;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.repository.CandidateCvDetailsRepository;
import com.talentpipe.candidate.repository.CandidateCvRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Limit;

@ExtendWith(MockitoExtension.class)
class CvDetailsExtractionRecorderTest {

    @Mock
    private CandidateCvRepository cvRepository;

    @Mock
    private CandidateCvDetailsRepository detailsRepository;

    @InjectMocks
    private CvDetailsExtractionRecorder recorder;

    @Test
    void prepareExtraction_reusesIdenticalUneditedExtractedDetails() {
        UUID cvId = UUID.randomUUID();
        UUID candidateId = UUID.randomUUID();
        CandidateCv cv = extractedCv(candidateId, "hash-1");
        CandidateCvDetails source = CandidateCvDetails.pending(UUID.randomUUID(), UUID.randomUUID());
        source.recordExtracted(sampleFields("Kasun"), "gemini-2.5-flash", Instant.now());

        when(cvRepository.findById(cvId)).thenReturn(Optional.of(cv));
        when(detailsRepository.findById(cvId)).thenReturn(Optional.empty());
        when(detailsRepository.findReusableByFileHash("hash-1", Limit.of(1)))
                .thenReturn(List.of(source));

        assertThat(recorder.prepareExtraction(cvId)).isEmpty();

        ArgumentCaptor<CandidateCvDetails> captor = ArgumentCaptor.forClass(CandidateCvDetails.class);
        verify(detailsRepository).save(captor.capture());
        assertThat(captor.getValue().getDetailsStatus()).isEqualTo(CvDetailsStatus.EXTRACTED);
        assertThat(captor.getValue().toStructuredFields().fullName()).isEqualTo("Kasun");
    }

    @Test
    void prepareExtraction_skipsWhenCandidateAlreadyEdited() {
        UUID cvId = UUID.randomUUID();
        UUID candidateId = UUID.randomUUID();
        CandidateCv cv = mock(CandidateCv.class);
        when(cv.getExtractionStatus()).thenReturn(CvExtractionStatus.EXTRACTED);
        CandidateCvDetails edited = CandidateCvDetails.pending(cvId, candidateId);
        edited.applyCandidateEdits(sampleFields("Manual Name"), Instant.now());

        when(cvRepository.findById(cvId)).thenReturn(Optional.of(cv));
        when(detailsRepository.findById(cvId)).thenReturn(Optional.of(edited));

        assertThat(recorder.prepareExtraction(cvId)).isEmpty();
        verify(detailsRepository, never()).save(any());
    }

    @Test
    void recordExtracted_neverOverwritesCandidateEditedRow() {
        UUID cvId = UUID.randomUUID();
        UUID candidateId = UUID.randomUUID();
        CandidateCv cv = mock(CandidateCv.class);
        CandidateCvDetails edited = CandidateCvDetails.pending(cvId, candidateId);
        edited.applyCandidateEdits(sampleFields("Corrected Name"), Instant.now());
        when(cvRepository.findById(cvId)).thenReturn(Optional.of(cv));
        when(detailsRepository.findById(cvId)).thenReturn(Optional.of(edited));

        recorder.recordExtracted(cvId, new ExtractedCvDetailsResult(
                false, true, "gemini-2.5-flash", sampleFields("AI Name")));

        assertThat(edited.toStructuredFields().fullName()).isEqualTo("Corrected Name");
        verify(detailsRepository, never()).save(any());
    }

    @Test
    void recordExtracted_emptyResult_recordsEmptyOrScanned() {
        UUID cvId = UUID.randomUUID();
        UUID candidateId = UUID.randomUUID();
        CandidateCv cv = mock(CandidateCv.class);
        when(cv.getCandidateId()).thenReturn(candidateId);
        when(cvRepository.findById(cvId)).thenReturn(Optional.of(cv));
        when(detailsRepository.findById(cvId)).thenReturn(Optional.empty());

        recorder.recordExtracted(cvId, new ExtractedCvDetailsResult(
                true, false, null, sampleFields(null)));

        ArgumentCaptor<CandidateCvDetails> captor = ArgumentCaptor.forClass(CandidateCvDetails.class);
        verify(detailsRepository).save(captor.capture());
        assertThat(captor.getValue().getDetailsStatus()).isEqualTo(CvDetailsStatus.EMPTY_OR_SCANNED);
    }

    private static CandidateCv extractedCv(UUID candidateId, String hash) {
        CandidateCv cv = mock(CandidateCv.class);
        when(cv.getCandidateId()).thenReturn(candidateId);
        when(cv.getExtractionStatus()).thenReturn(CvExtractionStatus.EXTRACTED);
        when(cv.getFileHashSha256()).thenReturn(hash);
        return cv;
    }

    private static StructuredCvFields sampleFields(String fullName) {
        return new StructuredCvFields(
                fullName, null, null, null, null, 4,
                List.of("Java"), List.of(), List.of(), List.of(), List.of());
    }
}

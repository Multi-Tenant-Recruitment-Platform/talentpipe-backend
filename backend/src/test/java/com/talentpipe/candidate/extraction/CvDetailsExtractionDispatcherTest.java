package com.talentpipe.candidate.extraction;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.ai.CvDetailsExtractor;
import com.talentpipe.ai.ExtractedCvDetailsResult;
import com.talentpipe.ai.StructuredCvFields;
import com.talentpipe.ai.UnreadableCvException;
import com.talentpipe.candidate.entity.CvDetailsStatus;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.event.CvExtractionCompletedEvent;
import com.talentpipe.candidate.event.CvTextExtractedEvent;
import com.talentpipe.candidate.extraction.CvExtractionRecorder.CvFile;
import com.talentpipe.common.storage.FileStorageService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

@ExtendWith(MockitoExtension.class)
class CvDetailsExtractionDispatcherTest {

    @Mock
    private ObjectProvider<CvDetailsExtractor> extractorProvider;

    @Mock
    private CvDetailsExtractor extractor;

    @Mock
    private FileStorageService storageService;

    @Mock
    private CvDetailsExtractionRecorder recorder;

    private CvDetailsExtractionDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        dispatcher = new CvDetailsExtractionDispatcher(extractorProvider, storageService, recorder);
    }

    @Test
    void onCvTextExtracted_noExtractorConfigured_skipsSafely() {
        when(extractorProvider.getIfAvailable()).thenReturn(null);

        dispatcher.onCvTextExtracted(new CvTextExtractedEvent(UUID.randomUUID()));

        verify(recorder, never()).prepareExtraction(any());
    }

    @Test
    void onCvTextExtracted_success_recordsExtractedResult() {
        UUID cvId = UUID.randomUUID();
        CvFile file = new CvFile("k/cv.pdf", "cv.pdf", "application/pdf");
        byte[] bytes = {1, 2, 3};
        ExtractedCvDetailsResult result = new ExtractedCvDetailsResult(
                false, true, "gemini-2.5-flash",
                new StructuredCvFields("Kasun", null, null, null, null, 3,
                        List.of("Java"), List.of(), List.of(), List.of(), List.of()));
        when(extractorProvider.getIfAvailable()).thenReturn(extractor);
        when(recorder.prepareExtraction(cvId)).thenReturn(Optional.of(file));
        when(storageService.load("k/cv.pdf")).thenReturn(bytes);
        when(extractor.extractDetails(bytes, "cv.pdf", "application/pdf")).thenReturn(result);

        dispatcher.onCvTextExtracted(new CvTextExtractedEvent(cvId));

        verify(recorder).recordExtracted(cvId, result);
    }

    @Test
    void onCvTextExtracted_unreadableFile_recordsFailed() {
        UUID cvId = UUID.randomUUID();
        CvFile file = new CvFile("k/bad.pdf", "bad.pdf", "application/pdf");
        when(extractorProvider.getIfAvailable()).thenReturn(extractor);
        when(recorder.prepareExtraction(cvId)).thenReturn(Optional.of(file));
        when(storageService.load("k/bad.pdf")).thenReturn(new byte[]{1});
        when(extractor.extractDetails(any(), any(), any())).thenThrow(new UnreadableCvException("bad"));

        dispatcher.onCvTextExtracted(new CvTextExtractedEvent(cvId));

        verify(recorder).recordTerminalStatus(cvId, CvDetailsStatus.FAILED);
    }

    @Test
    void onCvTextExtracted_transientException_swallowsAndLeavesPending() {
        UUID cvId = UUID.randomUUID();
        CvFile file = new CvFile("k/cv.pdf", "cv.pdf", "application/pdf");
        when(extractorProvider.getIfAvailable()).thenReturn(extractor);
        when(recorder.prepareExtraction(cvId)).thenReturn(Optional.of(file));
        when(storageService.load("k/cv.pdf")).thenReturn(new byte[]{1});
        when(extractor.extractDetails(any(), any(), any())).thenThrow(new IllegalStateException("down"));

        dispatcher.onCvTextExtracted(new CvTextExtractedEvent(cvId));

        verify(recorder, never()).recordExtracted(any(), any());
        verify(recorder, never()).recordTerminalStatus(any(), any());
    }

    @Test
    void onCvExtractionCompleted_mapsEmptyAndFailedWithoutCallingExtractor() {
        UUID cv1 = UUID.randomUUID();
        UUID cv2 = UUID.randomUUID();

        dispatcher.onCvExtractionCompleted(new CvExtractionCompletedEvent(cv1, CvExtractionStatus.EMPTY_OR_SCANNED));
        dispatcher.onCvExtractionCompleted(new CvExtractionCompletedEvent(cv2, CvExtractionStatus.FAILED));

        verify(recorder).recordTerminalStatus(cv1, CvDetailsStatus.EMPTY_OR_SCANNED);
        verify(recorder).recordTerminalStatus(cv2, CvDetailsStatus.FAILED);
        verify(extractorProvider, never()).getIfAvailable();
    }

    @Test
    void onCvTextExtracted_alreadyPreparedEmpty_doesNotLoadStorage() {
        UUID cvId = UUID.randomUUID();
        when(extractorProvider.getIfAvailable()).thenReturn(extractor);
        when(recorder.prepareExtraction(cvId)).thenReturn(Optional.empty());

        dispatcher.onCvTextExtracted(new CvTextExtractedEvent(cvId));

        verify(storageService, never()).load(any());
    }
}

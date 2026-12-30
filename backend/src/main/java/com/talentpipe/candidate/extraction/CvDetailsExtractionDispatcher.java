package com.talentpipe.candidate.extraction;

import com.talentpipe.ai.CvDetailsExtractor;
import com.talentpipe.ai.ExtractedCvDetailsResult;
import com.talentpipe.ai.UnreadableCvException;
import com.talentpipe.candidate.entity.CvDetailsStatus;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.event.CvExtractionCompletedEvent;
import com.talentpipe.candidate.event.CvTextExtractedEvent;
import com.talentpipe.candidate.extraction.CvExtractionRecorder.CvFile;
import com.talentpipe.common.storage.FileStorageService;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Runs structured CV detail extraction asynchronously after plain-text extraction commits.
 * Never logs CV content, filenames, or extracted personal details.
 */
@Component
public class CvDetailsExtractionDispatcher {

    private static final Logger log = LoggerFactory.getLogger(CvDetailsExtractionDispatcher.class);

    private final ObjectProvider<CvDetailsExtractor> extractorProvider;
    private final FileStorageService storageService;
    private final CvDetailsExtractionRecorder recorder;

    public CvDetailsExtractionDispatcher(ObjectProvider<CvDetailsExtractor> extractorProvider,
                                         FileStorageService storageService,
                                         CvDetailsExtractionRecorder recorder) {
        this.extractorProvider = extractorProvider;
        this.storageService = storageService;
        this.recorder = recorder;
    }

    @Async(CvDetailsExtractionConfig.CV_DETAILS_EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onCvTextExtracted(CvTextExtractedEvent event) {
        CvDetailsExtractor extractor = extractorProvider.getIfAvailable();
        if (extractor == null) {
            log.debug("No CV details extractor configured - CV {} details stay PENDING", event.cvId());
            return;
        }
        try {
            Optional<CvFile> file = recorder.prepareExtraction(event.cvId());
            file.ifPresent(cvFile -> extractAndStore(event.cvId(), cvFile, extractor));
        } catch (RuntimeException ex) {
            log.warn("CV {} details could not be extracted now ({})",
                    event.cvId(), ex.getClass().getSimpleName());
        }
    }

    @Async(CvDetailsExtractionConfig.CV_DETAILS_EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onCvExtractionCompleted(CvExtractionCompletedEvent event) {
        CvDetailsStatus targetStatus = event.status() == CvExtractionStatus.EMPTY_OR_SCANNED
                ? CvDetailsStatus.EMPTY_OR_SCANNED
                : CvDetailsStatus.FAILED;
        try {
            recorder.recordTerminalStatus(event.cvId(), targetStatus);
        } catch (RuntimeException ex) {
            log.warn("CV {} terminal details status {} was not recorded ({})",
                    event.cvId(), targetStatus, ex.getClass().getSimpleName());
        }
    }

    private void extractAndStore(UUID cvId, CvFile file, CvDetailsExtractor extractor) {
        byte[] bytes = storageService.load(file.storageKey());
        ExtractedCvDetailsResult result;
        try {
            result = extractor.extractDetails(bytes, file.fileName(), file.mimeType());
        } catch (UnreadableCvException ex) {
            recorder.recordTerminalStatus(cvId, CvDetailsStatus.FAILED);
            log.warn("CV {} details marked FAILED (unreadable file)", cvId);
            return;
        }
        if (result == null) {
            log.warn("CV {} details extractor returned null; row stays PENDING", cvId);
            return;
        }
        recorder.recordExtracted(cvId, result);
        log.info("Stored CV {} details: {}", cvId, result);
    }
}

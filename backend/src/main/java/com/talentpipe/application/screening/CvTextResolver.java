package com.talentpipe.application.screening;

import com.talentpipe.ai.CvTextExtractor;
import com.talentpipe.ai.ExtractedCvResult;
import com.talentpipe.ai.UnreadableCvException;
import com.talentpipe.application.screening.ScreeningContextLoader.ScreeningContext;
import com.talentpipe.candidate.dto.CandidateCvSnapshot;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.extraction.CvExtractionRecorder.CvFile;
import com.talentpipe.candidate.service.CandidateScreeningFacade;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

/**
 * Resolves plain CV text for AI screening outside any database transaction,
 * backfilling {@code PENDING} extractions when an applicant submits before the
 * upload-time extraction worker finishes.
 */
@Component
public class CvTextResolver {

    private static final Logger log = LoggerFactory.getLogger(CvTextResolver.class);

    static final int MIN_CV_CHARS = 50;
    static final int MAX_CV_CHARS = 50_000;

    private final CandidateScreeningFacade candidateScreeningFacade;
    private final CvTextExtractor cvTextExtractor;

    public CvTextResolver(CandidateScreeningFacade candidateScreeningFacade, CvTextExtractor cvTextExtractor) {
        this.candidateScreeningFacade = candidateScreeningFacade;
        this.cvTextExtractor = cvTextExtractor;
    }

    /** Result of attempting to obtain screenable CV text. */
    public sealed interface CvResolutionResult permits CvResolutionResult.Ready, CvResolutionResult.Unavailable {
        record Ready(String text) implements CvResolutionResult {
        }

        record Unavailable(String reason) implements CvResolutionResult {
        }
    }

    /** Resolves and bounds CV text for screening. Never runs inside an open TX. */
    public CvResolutionResult resolveText(ScreeningContext context) {
        if (context.cvId() == null || context.cv() == null) {
            return new CvResolutionResult.Unavailable("No CV attached to this application.");
        }
        CandidateCvSnapshot snapshot = context.cv();
        if (snapshot.status() == CvExtractionStatus.PENDING) {
            Optional<CvResolutionResult.Unavailable> backfillError = backfillExtraction(context.cvId());
            if (backfillError.isPresent()) {
                return backfillError.get();
            }
            snapshot = candidateScreeningFacade.refreshCvSnapshot(context.cvId()).orElse(snapshot);
        }
        return validateExtractedState(snapshot);
    }

    private Optional<CvResolutionResult.Unavailable> backfillExtraction(UUID cvId) {
        Optional<CvFile> maybeFile = candidateScreeningFacade.prepareBackfillExtraction(cvId);
        if (maybeFile.isEmpty()) {
            return Optional.empty();
        }
        CvFile file = maybeFile.get();
        try {
            byte[] bytes = candidateScreeningFacade.loadCvBytes(file.storageKey());
            ExtractedCvResult extracted = cvTextExtractor.extract(bytes, file.fileName(), file.mimeType());
            if (extracted == null) {
                candidateScreeningFacade.recordBackfilledFailure(cvId);
                return Optional.of(new CvResolutionResult.Unavailable("CV extraction returned no content."));
            }
            candidateScreeningFacade.recordBackfilledExtraction(cvId, extracted);
            return Optional.empty();
        } catch (UnreadableCvException ex) {
            log.warn("Backfill extraction rejected unreadable CV {}", cvId);
            candidateScreeningFacade.recordBackfilledFailure(cvId);
            return Optional.of(new CvResolutionResult.Unavailable("CV file could not be read for screening."));
        } catch (RestClientException ex) {
            log.warn("CV extraction service unavailable during backfill for CV {}: {}",
                    cvId, ex.getClass().getSimpleName());
            return Optional.of(new CvResolutionResult.Unavailable("CV extraction service unavailable."));
        }
    }

    private static CvResolutionResult validateExtractedState(CandidateCvSnapshot snapshot) {
        if (snapshot.status() == CvExtractionStatus.EMPTY_OR_SCANNED) {
            return new CvResolutionResult.Unavailable("CV contains no extractable text (scanned or empty file).");
        }
        if (snapshot.status() == CvExtractionStatus.FAILED) {
            return new CvResolutionResult.Unavailable("CV text extraction failed.");
        }
        if (snapshot.status() != CvExtractionStatus.EXTRACTED || snapshot.extractedText() == null) {
            return new CvResolutionResult.Unavailable("CV text is not ready for screening.");
        }
        String trimmed = snapshot.extractedText().trim();
        if (trimmed.length() < MIN_CV_CHARS) {
            return new CvResolutionResult.Unavailable("Extracted CV text is too short for AI screening.");
        }
        return new CvResolutionResult.Ready(truncateSafely(trimmed));
    }

    private static String truncateSafely(String text) {
        if (text.length() <= MAX_CV_CHARS) {
            return text;
        }
        int end = Character.isHighSurrogate(text.charAt(MAX_CV_CHARS - 1))
                ? MAX_CV_CHARS - 1
                : MAX_CV_CHARS;
        return text.substring(0, end);
    }
}

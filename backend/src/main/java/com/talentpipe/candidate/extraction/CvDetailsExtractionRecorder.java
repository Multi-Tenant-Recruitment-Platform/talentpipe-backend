package com.talentpipe.candidate.extraction;

import com.talentpipe.ai.ExtractedCvDetailsResult;
import com.talentpipe.candidate.entity.CandidateCv;
import com.talentpipe.candidate.entity.CandidateCvDetails;
import com.talentpipe.candidate.entity.CvDetailsStatus;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.extraction.CvExtractionRecorder.CvFile;
import com.talentpipe.candidate.repository.CandidateCvDetailsRepository;
import com.talentpipe.candidate.repository.CandidateCvRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Short {@code REQUIRES_NEW} transactions for persisting structured CV details so no
 * database connection stays open while the AI service parses the document.
 */
@Component
public class CvDetailsExtractionRecorder {

    private final CandidateCvRepository cvRepository;
    private final CandidateCvDetailsRepository detailsRepository;

    public CvDetailsExtractionRecorder(CandidateCvRepository cvRepository,
                                       CandidateCvDetailsRepository detailsRepository) {
        this.cvRepository = cvRepository;
        this.detailsRepository = detailsRepository;
    }

    /** Returns the CV file to parse, or empty when already processed, edited, or reused by hash. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<CvFile> prepareExtraction(UUID cvId) {
        Optional<CandidateCv> found = cvRepository.findById(cvId)
                .filter(cv -> cv.getExtractionStatus() == CvExtractionStatus.EXTRACTED);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        CandidateCv cv = found.get();
        Optional<CandidateCvDetails> existing = detailsRepository.findById(cvId);
        if (existing.isPresent() && !isEligibleForAiWrite(existing.get())) {
            return Optional.empty();
        }
        Optional<CandidateCvDetails> reusable =
                detailsRepository.findReusableByFileHash(cv.getFileHashSha256(), Limit.of(1))
                        .stream()
                        .findFirst();
        if (reusable.isPresent()) {
            CandidateCvDetails target = existing.orElseGet(() -> CandidateCvDetails.pending(cvId, cv.getCandidateId()));
            target.copyExtractedFrom(reusable.get());
            detailsRepository.save(target);
            return Optional.empty();
        }
        return Optional.of(new CvFile(cv.getStorageKey(), cv.getFileName(), cv.getMimeType()));
    }

    /** Persists extracted fields unless the candidate has already edited the row. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordExtracted(UUID cvId, ExtractedCvDetailsResult result) {
        Optional<CandidateCv> found = cvRepository.findById(cvId);
        if (found.isEmpty()) {
            return;
        }
        CandidateCvDetails target = detailsRepository.findById(cvId)
                .orElseGet(() -> CandidateCvDetails.pending(cvId, found.get().getCandidateId()));
        if (!isEligibleForAiWrite(target)) {
            return;
        }
        if (result.emptyOrScanned() || !result.detailsExtracted()) {
            target.recordTerminalStatus(CvDetailsStatus.EMPTY_OR_SCANNED, Instant.now());
        } else {
            target.recordExtracted(result.fields(), result.modelVersion(), Instant.now());
        }
        detailsRepository.save(target);
    }

    /** Persists EMPTY_OR_SCANNED or FAILED without calling the LLM. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordTerminalStatus(UUID cvId, CvDetailsStatus status) {
        Optional<CandidateCv> found = cvRepository.findById(cvId);
        if (found.isEmpty()) {
            return;
        }
        CandidateCvDetails target = detailsRepository.findById(cvId)
                .orElseGet(() -> CandidateCvDetails.pending(cvId, found.get().getCandidateId()));
        if (!isEligibleForAiWrite(target)) {
            return;
        }
        target.recordTerminalStatus(status, Instant.now());
        detailsRepository.save(target);
    }

    private static boolean isEligibleForAiWrite(CandidateCvDetails details) {
        return !details.isEditedByCandidate() && details.getDetailsStatus() == CvDetailsStatus.PENDING;
    }
}

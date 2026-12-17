package com.talentpipe.candidate.service;

import com.talentpipe.ai.ExtractedCvResult;
import com.talentpipe.candidate.dto.ApplicantSummary;
import com.talentpipe.candidate.dto.CandidateCvSnapshot;
import com.talentpipe.candidate.entity.Candidate;
import com.talentpipe.candidate.entity.CandidateCv;
import com.talentpipe.candidate.extraction.CvExtractionRecorder;
import com.talentpipe.candidate.extraction.CvExtractionRecorder.CvFile;
import com.talentpipe.candidate.repository.CandidateCvRepository;
import com.talentpipe.candidate.repository.CandidateRepository;
import com.talentpipe.common.storage.FileStorageService;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Public facade exposing candidate profile summaries and CV extraction
 * access as DTOs across module boundaries.
 */
@Service
public class CandidateScreeningFacade {

    private final CandidateCvRepository cvRepository;
    private final CandidateRepository candidateRepository;
    private final CvExtractionRecorder extractionRecorder;
    private final FileStorageService storageService;

    public CandidateScreeningFacade(CandidateCvRepository cvRepository,
                                    CandidateRepository candidateRepository,
                                    CvExtractionRecorder extractionRecorder,
                                    FileStorageService storageService) {
        this.cvRepository = cvRepository;
        this.candidateRepository = candidateRepository;
        this.extractionRecorder = extractionRecorder;
        this.storageService = storageService;
    }

    /** Loads the specific CV pinned to an application (active or archived). */
    @Transactional(readOnly = true)
    public Optional<CandidateCvSnapshot> findCvForScreening(UUID cvId, UUID candidateId) {
        if (cvId == null || candidateId == null) {
            return Optional.empty();
        }
        return cvRepository.findById(cvId)
                .filter(cv -> cv.getCandidateId().equals(candidateId))
                .map(CandidateScreeningFacade::toSnapshot);
    }

    /** Re-reads the latest extraction state for a known CV after backfill or concurrent extraction. */
    @Transactional(readOnly = true)
    public Optional<CandidateCvSnapshot> refreshCvSnapshot(UUID cvId) {
        if (cvId == null) {
            return Optional.empty();
        }
        return cvRepository.findById(cvId).map(CandidateScreeningFacade::toSnapshot);
    }

    /** Prepares an unextracted CV for backfill, resolving identical file hashes in a short TX. */
    public Optional<CvFile> prepareBackfillExtraction(UUID cvId) {
        return extractionRecorder.findFileToExtract(cvId);
    }

    /** Loads raw CV bytes outside any database transaction. */
    public byte[] loadCvBytes(String storageKey) {
        return storageService.load(storageKey);
    }

    /** Persists a backfilled extraction result in a dedicated transaction. */
    public void recordBackfilledExtraction(UUID cvId, ExtractedCvResult result) {
        extractionRecorder.recordExtracted(cvId, result);
    }

    /** Marks a backfilled extraction attempt as unreadable in a dedicated transaction. */
    public void recordBackfilledFailure(UUID cvId) {
        extractionRecorder.recordUnreadable(cvId);
    }

    /** Batch-fetches candidate display summaries without N+1 queries. */
    @Transactional(readOnly = true)
    public Map<UUID, ApplicantSummary> findApplicantSummaries(Collection<UUID> candidateIds) {
        if (candidateIds == null || candidateIds.isEmpty()) {
            return Map.of();
        }
        return candidateRepository.findAllById(candidateIds).stream()
                .collect(Collectors.toMap(Candidate::getId, CandidateScreeningFacade::toSummary));
    }

    private static CandidateCvSnapshot toSnapshot(CandidateCv cv) {
        CvFile file = new CvFile(cv.getStorageKey(), cv.getFileName(), cv.getMimeType());
        return new CandidateCvSnapshot(cv.getExtractionStatus(), cv.getExtractedText(), file);
    }

    private static ApplicantSummary toSummary(Candidate candidate) {
        return new ApplicantSummary(candidate.getId(), candidate.getFullName(), candidate.getEmail());
    }
}

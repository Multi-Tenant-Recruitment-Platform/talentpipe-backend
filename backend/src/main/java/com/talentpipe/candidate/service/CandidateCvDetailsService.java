package com.talentpipe.candidate.service;

import com.talentpipe.ai.StructuredCvFields;
import com.talentpipe.candidate.dto.CandidateCvDetailsResponse;
import com.talentpipe.candidate.dto.CvWarningResponse;
import com.talentpipe.candidate.dto.UpdateCandidateCvDetailsRequest;
import com.talentpipe.candidate.entity.CandidateCv;
import com.talentpipe.candidate.entity.CandidateCvDetails;
import com.talentpipe.candidate.mapper.CandidateCvDetailsMapper;
import com.talentpipe.candidate.repository.CandidateCvDetailsRepository;
import com.talentpipe.common.exception.ConcurrentUpdateException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Candidate-facing read/correction service and narrow cross-module reader for CV details.
 * Edits stay scoped to {@code candidate_cv_details} — account fields and embeddings stay untouched.
 */
@Service
public class CandidateCvDetailsService {

    private static final Logger log = LoggerFactory.getLogger(CandidateCvDetailsService.class);
    private static final String NO_ACTIVE_CV = "No active CV found for candidate";
    private static final String STALE_VERSION =
            "CV details changed after you opened them. Reload the page and try again.";

    private final CandidateCvService cvService;
    private final CandidateCvDetailsRepository detailsRepository;
    private final CandidateCvDetailsMapper mapper;

    public CandidateCvDetailsService(CandidateCvService cvService,
                                     CandidateCvDetailsRepository detailsRepository,
                                     CandidateCvDetailsMapper mapper) {
        this.cvService = cvService;
        this.detailsRepository = detailsRepository;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public CandidateCvDetailsResponse getActiveCvDetails(UUID candidateId) {
        CandidateCv activeCv = requireActiveCv(candidateId);
        CandidateCvDetailsResponse response = detailsRepository.findByCvIdAndCandidateId(activeCv.getId(), candidateId)
                .map(mapper::toResponse)
                .orElseGet(() -> mapper.pendingResponse(activeCv.getId()));
        return response.withWarning(CvWarningResponse.forCandidate(activeCv.getExtractionStatus()));
    }

    @Transactional
    public CandidateCvDetailsResponse updateActiveCvDetails(
            UUID candidateId, UpdateCandidateCvDetailsRequest request) {
        CandidateCv activeCv = requireActiveCv(candidateId);
        CandidateCvDetails details = detailsRepository
                .findByCvIdAndCandidateId(activeCv.getId(), candidateId)
                .orElseGet(() -> newPendingAfterVersionCheck(activeCv, candidateId, request.version()));

        if (details.getVersion() != request.version()) {
            throw new ConcurrentUpdateException(STALE_VERSION);
        }
        StructuredCvFields sanitized = mapper.sanitizeRequest(request);
        details.applyCandidateEdits(sanitized, Instant.now());
        CandidateCvDetails saved = saveCheckingRace(details);
        log.info("Candidate {} corrected CV {} details (version={})",
                candidateId, activeCv.getId(), saved.getVersion());
        return mapper.toResponse(saved);
    }

    private CandidateCvDetails saveCheckingRace(CandidateCvDetails details) {
        try {
            return detailsRepository.saveAndFlush(details);
        } catch (DataIntegrityViolationException | ObjectOptimisticLockingFailureException ex) {
            throw new ConcurrentUpdateException(STALE_VERSION);
        }
    }

    @Transactional(readOnly = true)
    public Optional<CandidateCvDetailsResponse> findDetailsForCv(UUID cvId, UUID candidateId) {
        return detailsRepository.findByCvIdAndCandidateId(cvId, candidateId)
                .map(mapper::toResponse);
    }

    @Transactional(readOnly = true)
    public Optional<CandidateCvDetailsResponse> findMaskedDetailsForCv(UUID cvId, UUID candidateId) {
        return findDetailsForCv(cvId, candidateId).map(mapper::toMaskedView);
    }

    private CandidateCv requireActiveCv(UUID candidateId) {
        return cvService.getActiveCv(candidateId)
                .orElseThrow(() -> new ResourceNotFoundException(NO_ACTIVE_CV));
    }

    private static CandidateCvDetails newPendingAfterVersionCheck(
            CandidateCv activeCv, UUID candidateId, long requestedVersion) {
        if (requestedVersion != 0L) {
            throw new ConcurrentUpdateException(STALE_VERSION);
        }
        return CandidateCvDetails.pending(activeCv.getId(), candidateId);
    }
}

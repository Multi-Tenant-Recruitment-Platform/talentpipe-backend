package com.talentpipe.candidate.service;

import com.talentpipe.candidate.entity.Candidate;
import com.talentpipe.candidate.entity.CandidateCv;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.event.CvUploadedEvent;
import com.talentpipe.candidate.repository.CandidateCvRepository;
import com.talentpipe.candidate.repository.CandidateCvRepository.CvExtractionStatusView;
import com.talentpipe.candidate.validator.CandidateCvValidator;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.common.storage.FileStorageService;
import com.talentpipe.common.util.TransactionOutcome;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Manages candidate CV lifecycle, SHA-256 deduplication, versioning, and storage.
 */
@Service
public class CandidateCvService {

    private static final Logger log = LoggerFactory.getLogger(CandidateCvService.class);
    private static final String CV_CATEGORY = "cvs";

    private final CandidateCvRepository cvRepository;
    private final CandidateCvValidator cvValidator;
    private final FileStorageService storageService;
    private final TalentPoolAuditService auditService;
    private final ApplicationEventPublisher events;

    public record CvDownloadPayload(String fileName, String mimeType, byte[] data) {
        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof CvDownloadPayload that)) return false;
            return Objects.equals(fileName, that.fileName)
                    && Objects.equals(mimeType, that.mimeType)
                    && Arrays.equals(data, that.data);
        }

        @Override
        public int hashCode() {
            int result = Objects.hash(fileName, mimeType);
            result = 31 * result + Arrays.hashCode(data);
            return result;
        }

        @Override
        public String toString() {
            return "CvDownloadPayload[fileName=" + fileName + ", mimeType=" + mimeType
                    + ", dataLength=" + (data != null ? data.length : 0) + "]";
        }
    }

    public CandidateCvService(CandidateCvRepository cvRepository,
                              CandidateCvValidator cvValidator,
                              FileStorageService storageService,
                              TalentPoolAuditService auditService,
                              ApplicationEventPublisher events) {
        this.cvRepository = cvRepository;
        this.cvValidator = cvValidator;
        this.storageService = storageService;
        this.auditService = auditService;
        this.events = events;
    }

    /** Returns the active CV for the candidate, if one exists. */
    @Transactional(readOnly = true)
    public Optional<CandidateCv> getActiveCv(UUID candidateId) {
        return findActiveCv(candidateId);
    }

    /**
     * The id of the candidate's active CV, if there is one — for modules that keep
     * a reference to a CV, such as an application to the one it was made with.
     */
    @Transactional(readOnly = true)
    public Optional<UUID> findActiveCvId(UUID candidateId) {
        return cvRepository.findActiveCvId(candidateId);
    }

    /** Batch-reads extraction statuses without loading CV text (avoids N+1 queries). */
    @Transactional(readOnly = true)
    public Map<UUID, CvExtractionStatus> findExtractionStatuses(Collection<UUID> cvIds) {
        if (cvIds == null || cvIds.isEmpty()) {
            return Map.of();
        }
        return cvRepository.findExtractionStatusesByIdIn(cvIds).stream()
                .collect(Collectors.toMap(CvExtractionStatusView::getId, CvExtractionStatusView::getExtractionStatus));
    }

    private Optional<CandidateCv> findActiveCv(UUID candidateId) {
        return cvRepository.findFirstByCandidateIdAndIsActiveTrue(candidateId);
    }

    /**
     * Validates, digests, stores, and versions a new CV for the candidate.
     * If the uploaded file is identical in content to the active CV, the upload is skipped idempotently.
     *
     * <p>Once the upload has committed, the CV's text is extracted in the background
     * ({@code CvExtractionDispatcher}); until then it is PENDING.</p>
     */
    @Transactional
    public CandidateCv uploadCv(Candidate candidate, MultipartFile file) {
        cvValidator.validate(file);

        byte[] bytes = bytesOf(file);
        String sha256 = calculateSha256(bytes);
        Optional<CandidateCv> currentActive = findActiveCv(candidate.getId());

        // Idempotency check: identical file content avoids redundant storage
        if (currentActive.isPresent() && sha256.equals(currentActive.get().getFileHashSha256())) {
            log.info("CV upload identical to active CV for candidate {}, skipping re-upload", candidate.getId());
            return currentActive.get();
        }

        Instant now = Instant.now();
        int nextVersion = 1;

        if (currentActive.isPresent()) {
            CandidateCv oldCv = currentActive.get();
            oldCv.archive(now);
            // Written before the new one is inserted: only one CV may be active (uq_candidate_active_cv).
            cvRepository.saveAndFlush(oldCv);
            nextVersion = oldCv.getVersion() + 1;
        }

        String storedKey = storeFile(candidate.getId(), file, bytes);

        try {
            CandidateCv newCv = new CandidateCv(
                    candidate.getId(),
                    file.getOriginalFilename(),
                    storedKey,
                    file.getContentType(),
                    file.getSize(),
                    sha256,
                    nextVersion);

            CandidateCv saved = cvRepository.save(newCv);
            auditService.recordEvent(candidate.getId(), "UPDATED_CV", true, saved.getId());
            events.publishEvent(new CvUploadedEvent(saved.getId()));
            log.info("Uploaded version {} CV for candidate {}", nextVersion, candidate.getId());
            return saved;
        } catch (RuntimeException e) {
            storageService.delete(storedKey);
            throw e;
        }
    }

    /**
     * Keeps the CV a candidate sent with one application and returns its id.
     *
     * <p>It belongs to that application only: the CV on the candidate's profile stays
     * the active one, and sending a CV to one company does not join the Talent Pool.
     * A file the candidate has already stored is used again rather than stored twice.</p>
     */
    @Transactional
    public UUID storeForApplication(UUID candidateId, MultipartFile file) {
        cvValidator.validate(file);

        byte[] bytes = bytesOf(file);
        String sha256 = calculateSha256(bytes);
        Optional<CandidateCv> stored =
                cvRepository.findFirstByCandidateIdAndFileHashSha256OrderByUploadedAtDesc(candidateId, sha256);
        if (stored.isPresent()) {
            return stored.get().getId();
        }

        String storedKey = storeFile(candidateId, file, bytes);
        // The application is saved in the same transaction; if that fails, the file must not stay behind.
        TransactionOutcome.afterRollback(() -> storageService.delete(storedKey));

        CandidateCv cv = new CandidateCv(candidateId, file.getOriginalFilename(), storedKey, file.getContentType(),
                file.getSize(), sha256, cvRepository.countByCandidateId(candidateId) + 1);
        cv.archive(Instant.now());
        CandidateCv saved = cvRepository.save(cv);
        events.publishEvent(new CvUploadedEvent(saved.getId()));
        return saved.getId();
    }

    private static byte[] bytesOf(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new IllegalArgumentException("Failed to read CV file bytes", e);
        }
    }

    private String storeFile(UUID candidateId, MultipartFile file, byte[] bytes) {
        return storageService.store("candidate", candidateId, CV_CATEGORY, file.getOriginalFilename(), bytes,
                file.getContentType());
    }

    /**
     * Marks the active CV as removed while the candidate remains in the Talent Pool.
     */
    @Transactional
    public void removeActiveCv(Candidate candidate) {
        if (archiveActiveCv(candidate)) {
            auditService.recordEvent(candidate.getId(), "REMOVED_CV", true, null);
            log.info("Removed active CV for candidate {}", candidate.getId());
        }
    }

    /**
     * Archives any active CV when a candidate leaves the Talent Pool.
     */
    @Transactional
    public void deactivateForLeavingPool(Candidate candidate) {
        boolean archived = archiveActiveCv(candidate);
        auditService.recordEvent(candidate.getId(), "LEFT_POOL", false, null);
        if (archived) {
            log.info("Deactivated CV because candidate {} left the talent pool", candidate.getId());
        }
    }

    private boolean archiveActiveCv(Candidate candidate) {
        Optional<CandidateCv> current = findActiveCv(candidate.getId());
        if (current.isPresent()) {
            CandidateCv cv = current.get();
            cv.archive(Instant.now());
            cvRepository.save(cv);
            return true;
        }
        return false;
    }

    /**
     * Loads the active CV content for download.
     */
    @Transactional(readOnly = true)
    public CvDownloadPayload loadActiveCvResource(UUID candidateId) {
        CandidateCv cv = findActiveCv(candidateId)
                .orElseThrow(() -> new ResourceNotFoundException("No active CV found for candidate"));

        byte[] data = storageService.load(cv.getStorageKey());
        return new CvDownloadPayload(cv.getFileName(), cv.getMimeType(), data);
    }

    /**
     * Loads one particular CV of a candidate — the one an application was made
     * with, which may since have been replaced or archived.
     *
     * @throws ResourceNotFoundException when it does not exist or is not this candidate's
     */
    @Transactional(readOnly = true)
    public CvDownloadPayload loadCvResource(UUID cvId, UUID candidateId) {
        CandidateCv cv = cvRepository.findById(cvId)
                .filter(found -> found.getCandidateId().equals(candidateId))
                .orElseThrow(() -> new ResourceNotFoundException("CV not found"));
        byte[] data = storageService.load(cv.getStorageKey());
        return new CvDownloadPayload(cv.getFileName(), cv.getMimeType(), data);
    }

    private String calculateSha256(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(data);
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 digest unavailable", e);
        }
    }
}

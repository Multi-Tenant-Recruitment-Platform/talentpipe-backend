package com.talentpipe.candidate.service;

import com.talentpipe.auth.entity.UserStatus;
import com.talentpipe.candidate.dto.CandidateCvResponse;
import com.talentpipe.candidate.dto.MyCandidateProfileResponse;
import com.talentpipe.candidate.dto.UpdateCandidateProfileRequest;
import com.talentpipe.candidate.entity.Candidate;
import com.talentpipe.candidate.entity.CandidateCv;
import com.talentpipe.candidate.repository.CandidateRepository;
import com.talentpipe.candidate.validator.CandidateNicValidator;
import com.talentpipe.candidate.validator.CandidatePhotoValidator;
import com.talentpipe.common.exception.AccountNotVerifiedException;
import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.ErrorCode;
import com.talentpipe.common.storage.CanonicalMediaType;
import com.talentpipe.common.storage.StorageCleanupRequestedEvent;
import com.talentpipe.common.util.RasterImageInspector;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import com.talentpipe.common.exception.DuplicateResourceException;
import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.common.storage.FileStorageService;
import com.talentpipe.common.util.HtmlSanitizer;
import com.talentpipe.common.util.PhoneValidator;
import java.io.IOException;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Facade service for candidate profile management, coordinating personal details,
 * profile photos, talent pool membership, and versioned CV uploads.
 */
@Service
public class CandidateProfileService {

    private static final Logger log = LoggerFactory.getLogger(CandidateProfileService.class);
    private static final String PHOTO_CATEGORY = "photos";

    private final CandidateRepository candidateRepository;
    private final CandidateCvService cvService;
    private final CandidatePhotoValidator photoValidator;
    private final FileStorageService storageService;
    private final TalentPoolAuditService auditService;
    private final HtmlSanitizer htmlSanitizer;
    private final ApplicationEventPublisher eventPublisher;
    private final RasterImageInspector imageInspector = new RasterImageInspector();

    @Autowired
    public CandidateProfileService(CandidateRepository candidateRepository,
                                   CandidateCvService cvService,
                                   CandidatePhotoValidator photoValidator,
                                   FileStorageService storageService,
                                   TalentPoolAuditService auditService,
                                   HtmlSanitizer htmlSanitizer,
                                   ApplicationEventPublisher eventPublisher) {
        this.candidateRepository = candidateRepository;
        this.cvService = cvService;
        this.photoValidator = photoValidator;
        this.storageService = storageService;
        this.auditService = auditService;
        this.htmlSanitizer = htmlSanitizer;
        this.eventPublisher = eventPublisher;
    }

    public CandidateProfileService(CandidateRepository candidateRepository,
                                   CandidateCvService cvService,
                                   CandidatePhotoValidator photoValidator,
                                   FileStorageService storageService,
                                   TalentPoolAuditService auditService,
                                   HtmlSanitizer htmlSanitizer) {
        this(candidateRepository, cvService, photoValidator, storageService,
                auditService, htmlSanitizer, null);
    }

    /**
     * Retrieves the candidate's profile along with active CV information.
     */
    @Transactional(readOnly = true)
    public MyCandidateProfileResponse getProfile(UUID candidateId) {
        Candidate candidate = findVerifiedCandidate(candidateId);
        return buildProfileResponse(candidate);
    }

    /**
     * Updates candidate personal data, profile photo, and talent pool CV.
     */
    @Transactional
    public MyCandidateProfileResponse updateProfile(UUID candidateId, UpdateCandidateProfileRequest request) {
        Candidate candidate = findVerifiedCandidate(candidateId);

        String sanitizedFullName = sanitizeFullName(request.getFullName());
        String normalizedEmail = normalizeEmail(request.getEmail(), candidate);
        String normalizedNic = normalizeAndValidateNic(request.getIdentityCardNumber());
        String normalizedPhone = normalizeAndValidatePhone(request.getPhone());

        handlePhotoUpdate(candidate, request.getPhoto(), request.getRemovePhoto());
        handleTalentPoolAndCv(candidate, request.isAddToTalentPool(), request.getCv(), request.getRemoveCv());

        candidate.updateProfile(
                sanitizedFullName,
                normalizedEmail,
                normalizedNic,
                normalizedPhone,
                request.isAddToTalentPool());

        candidateRepository.save(candidate);
        log.info("Successfully updated profile for candidate {}", candidateId);

        return buildProfileResponse(candidate);
    }

    // ---------------------------------------------------------------- private

    private MyCandidateProfileResponse buildProfileResponse(Candidate candidate) {
        Optional<CandidateCv> activeCv = cvService.getActiveCv(candidate.getId());

        CandidateCvResponse cvResponse = activeCv
                .map(cv -> new CandidateCvResponse(cv.getFileName(), cv.getFileSizeBytes(), cv.getStorageUrl()))
                .orElse(null);

        return new MyCandidateProfileResponse(
                candidate.getId(),
                candidate.getFullName(),
                candidate.getEmail(),
                candidate.getContactNumber(),
                candidate.getIdentityCardNumber(),
                candidate.getPhotoUrl(),
                candidate.isInTalentPool(),
                cvResponse);
    }

    private Candidate findVerifiedCandidate(UUID candidateId) {
        Candidate candidate = candidateRepository.findById(candidateId)
                .orElseThrow(() -> new ResourceNotFoundException("Candidate profile not found"));

        if (candidate.getStatus() == UserStatus.PENDING_VERIFICATION) {
            throw new AccountNotVerifiedException("Email is not verified yet. Please verify your email first.");
        }
        if (candidate.getStatus() != UserStatus.ACTIVE) {
            throw new InvalidRequestException("Candidate account is inactive.");
        }
        return candidate;
    }

    private String sanitizeFullName(String fullName) {
        if (fullName == null || fullName.isBlank()) {
            throw new InvalidRequestException("Full name cannot be blank.");
        }
        String sanitized = htmlSanitizer.sanitize(fullName).trim();
        if (sanitized.isEmpty()) {
            throw new InvalidRequestException("Full name must contain valid text characters.");
        }
        return sanitized;
    }

    private String normalizeEmail(String email, Candidate candidate) {
        // Zero-break bridge: omitting email or resending the unchanged current email is a no-op;
        // changing email requires the dedicated password-verified email-change flow.
        if (email == null || email.isBlank()) {
            return candidate.getEmail();
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        if (!normalized.equals(candidate.getEmail())) {
            throw new BusinessRuleException(
                    ErrorCode.EMAIL_CHANGE_REQUIRES_VERIFICATION,
                    "Changing your email requires password confirmation and inbox verification.");
        }
        return candidate.getEmail();
    }

    private String normalizeAndValidateNic(String nic) {
        return CandidateNicValidator.normalizeAndValidate(nic);
    }

    private String normalizeAndValidatePhone(String phone) {
        if (phone == null || phone.isBlank()) {
            return null;
        }
        String trimmed = phone.trim();
        if (!PhoneValidator.isValidPhone(trimmed)) {
            throw new InvalidRequestException("Enter a valid phone number, like +94 77 123 4567.");
        }
        return trimmed;
    }

    private void handlePhotoUpdate(Candidate candidate, MultipartFile photo, Boolean removePhoto) {
        if (Boolean.TRUE.equals(removePhoto)) {
            if (candidate.getPhotoUrl() != null) {
                String oldPhotoUrl = candidate.getPhotoUrl();
                candidate.setPhotoUrl(null);
                scheduleCleanup(oldPhotoUrl, null);
                log.info("Scheduled profile photo deletion for candidate {}", candidate.getId());
            }
            return;
        }

        if (photo != null && !photo.isEmpty()) {
            photoValidator.validate(photo);
            String oldPhotoUrl = candidate.getPhotoUrl();

            try {
                byte[] rawBytes = photo.getBytes();
                CanonicalMediaType mediaType = imageInspector.inspect(rawBytes, photo.getOriginalFilename());
                byte[] sanitized = imageInspector.stripMetadata(rawBytes, mediaType);
                String photoUrl = storageService.store(
                        "candidate",
                        candidate.getId(),
                        PHOTO_CATEGORY,
                        "photo" + mediaType.extension(),
                        sanitized,
                        mediaType.mimeType());
                candidate.setPhotoUrl(photoUrl);
                scheduleCleanup(oldPhotoUrl, photoUrl);
                log.info("Stored new profile photo for candidate {}", candidate.getId());
            } catch (IOException e) {
                throw new IllegalStateException("Failed to read photo data", e);
            }
        }
    }

    private void scheduleCleanup(String previousUrl, String newUrl) {
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new StorageCleanupRequestedEvent(previousUrl, newUrl));
            return;
        }
        if (previousUrl != null && !previousUrl.isBlank()) {
            storageService.delete(previousUrl);
        }
    }

    private void handleTalentPoolAndCv(Candidate candidate, boolean addToTalentPool,
                                       MultipartFile cvFile, Boolean removeCv) {
        boolean wasInPool = candidate.isInTalentPool();

        if (addToTalentPool) {
            if (!wasInPool) {
                auditService.recordEvent(candidate.getId(), "JOINED_POOL", true, null);
                log.info("Candidate {} joined the talent pool", candidate.getId());
            }
            if (cvFile != null && !cvFile.isEmpty()) {
                cvService.uploadCv(candidate, cvFile);
            } else if (Boolean.TRUE.equals(removeCv)) {
                cvService.removeActiveCv(candidate);
            }
        } else {
            if (cvFile != null && !cvFile.isEmpty()) {
                throw new InvalidRequestException(
                        "Cannot upload a CV when not participating in the Talent Pool. Set addToTalentPool to true.");
            }
            if (wasInPool) {
                cvService.deactivateForLeavingPool(candidate);
            }
        }
    }
}

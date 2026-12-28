package com.talentpipe.candidate.service;

import com.talentpipe.auth.entity.UserStatus;
import com.talentpipe.candidate.entity.Candidate;
import com.talentpipe.candidate.repository.CandidateRepository;
import com.talentpipe.common.exception.AccountNotVerifiedException;
import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.common.storage.FileStorageService;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loads candidate profile photos from private storage for authenticated,
 * authorised callers. Photos are never exposed as public URLs: the candidate's
 * own page uses this service through {@code GET /candidates/me/photo}, and a
 * company member reaches one only through an application they may review
 * (and never while blind mode hides the applicant's identity).
 */
@Service
public class CandidatePhotoService {

    /** The authenticated endpoint the candidate's profile links to. */
    public static final String OWN_PHOTO_URL = "/api/v1/candidates/me/photo";

    private final CandidateRepository candidateRepository;
    private final FileStorageService storageService;

    public CandidatePhotoService(CandidateRepository candidateRepository, FileStorageService storageService) {
        this.candidateRepository = candidateRepository;
        this.storageService = storageService;
    }

    public record PhotoPayload(byte[] data, String mimeType) {

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof PhotoPayload payload)) {
                return false;
            }
            return Objects.equals(mimeType, payload.mimeType) && Arrays.equals(data, payload.data);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(mimeType) + Arrays.hashCode(data);
        }

        @Override
        public String toString() {
            return "PhotoPayload[mimeType=" + mimeType + ", dataLength=" + (data == null ? 0 : data.length) + "]";
        }
    }

    /** The signed-in candidate's own photo. */
    @Transactional(readOnly = true)
    public PhotoPayload loadOwn(UUID candidateId) {
        Candidate candidate = candidateRepository.findById(candidateId)
                .orElseThrow(() -> new ResourceNotFoundException("Profile photo not found"));
        if (candidate.getStatus() == UserStatus.PENDING_VERIFICATION) {
            throw new AccountNotVerifiedException("Email is not verified yet. Please verify your email first.");
        }
        if (candidate.getStatus() != UserStatus.ACTIVE) {
            throw new InvalidRequestException("Candidate account is inactive.");
        }
        return loadPhoto(candidate);
    }

    /**
     * A candidate's photo for a company flow that has already authorised the
     * application and checked blind mode.
     */
    @Transactional(readOnly = true)
    public PhotoPayload loadForCandidate(UUID candidateId) {
        Candidate candidate = candidateRepository.findById(candidateId)
                .orElseThrow(() -> new ResourceNotFoundException("Profile photo not found"));
        return loadPhoto(candidate);
    }

    private PhotoPayload loadPhoto(Candidate candidate) {
        String storageKey = candidate.getPhotoUrl();
        if (storageKey == null || storageKey.isBlank()) {
            throw new ResourceNotFoundException("Profile photo not found");
        }
        byte[] data = storageService.load(storageKey);
        return new PhotoPayload(data, detectImageMime(data));
    }

    /** Magic-byte sniffing; the upload validator only accepts these three formats. */
    static String detectImageMime(byte[] data) {
        if (data != null && data.length >= 4
                && (data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') {
            return "image/png";
        }
        if (data != null && data.length >= 3
                && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (data != null && data.length >= 12
                && startsWith(data, 0, "RIFF") && startsWith(data, 8, "WEBP")) {
            return "image/webp";
        }
        return "application/octet-stream";
    }

    private static boolean startsWith(byte[] data, int offset, String text) {
        byte[] expected = text.getBytes(StandardCharsets.US_ASCII);
        if (data.length < offset + expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if (data[offset + i] != expected[i]) {
                return false;
            }
        }
        return true;
    }
}

package com.talentpipe.candidate.service;

import com.talentpipe.auth.entity.UserStatus;
import com.talentpipe.candidate.dto.CandidateProfile;
import com.talentpipe.candidate.dto.CandidateRegisterRequest;
import com.talentpipe.candidate.entity.Candidate;
import com.talentpipe.candidate.repository.CandidateRepository;
import com.talentpipe.candidate.validator.CandidateNicValidator;
import com.talentpipe.common.exception.DuplicateResourceException;
import com.talentpipe.common.util.HtmlSanitizer;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Candidate lifecycle operations (PB-006) with HTML sanitization and optional
 * non-enumerating registration mode (flipped to true in Phase 3 after frontend rollout).
 */
@Service
public class CandidateService {

    private static final Logger log = LoggerFactory.getLogger(CandidateService.class);

    private final CandidateRepository candidateRepository;
    private final CandidateVerificationService verificationService;
    private final PasswordEncoder passwordEncoder;
    private final HtmlSanitizer htmlSanitizer;
    private final boolean nonEnumeratingRegistration;

    @Autowired
    public CandidateService(CandidateRepository candidateRepository,
                            CandidateVerificationService verificationService,
                            PasswordEncoder passwordEncoder,
                            HtmlSanitizer htmlSanitizer,
                            @Value("${talentpipe.security.registration.non-enumerating:false}")
                            boolean nonEnumeratingRegistration) {
        this.candidateRepository = candidateRepository;
        this.verificationService = verificationService;
        this.passwordEncoder = passwordEncoder;
        this.htmlSanitizer = htmlSanitizer;
        this.nonEnumeratingRegistration = nonEnumeratingRegistration;
    }

    public CandidateService(CandidateRepository candidateRepository,
                            CandidateVerificationService verificationService,
                            PasswordEncoder passwordEncoder) {
        this(candidateRepository, verificationService, passwordEncoder, new HtmlSanitizer(), false);
    }

    @Transactional
    public CandidateProfile register(CandidateRegisterRequest request) {
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        if (candidateRepository.existsByEmail(email)) {
            if (nonEnumeratingRegistration) {
                log.info("Duplicate candidate registration suppressed (non-enumerating mode)");
                return null;
            }
            throw new DuplicateResourceException("That email address cannot be used.");
        }

        String normalizedNic = CandidateNicValidator.normalizeAndValidate(request.identityCardNumber());
        String cleanName = sanitizeRequired(request.fullName(), "Full name");
        String cleanAddress = sanitizeRequired(request.address(), "Address");

        Candidate candidate = candidateRepository.save(new Candidate(
                email,
                passwordEncoder.encode(request.password()),
                cleanName,
                normalizedNic,
                cleanAddress,
                request.contactNumber().trim(),
                UserStatus.PENDING_VERIFICATION));

        verificationService.issueAndSend(candidate);
        log.info("Registered candidate {} - verification email queued", candidate.getId());
        return CandidateAuthService.toProfile(candidate);
    }

    private String sanitizeRequired(String raw, String label) {
        String sanitized = htmlSanitizer.sanitize(raw);
        String trimmed = sanitized == null ? "" : sanitized.trim();
        if (trimmed.isEmpty()) {
            throw new com.talentpipe.common.exception.InvalidRequestException(
                    label + " must contain valid text characters.");
        }
        return trimmed;
    }
}

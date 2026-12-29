package com.talentpipe.candidate.service;

import com.talentpipe.auth.entity.UserStatus;
import com.talentpipe.candidate.dto.CandidateCredentialCheck;
import com.talentpipe.candidate.dto.CandidateProfile;
import com.talentpipe.candidate.entity.Candidate;
import com.talentpipe.candidate.repository.CandidateRepository;
import com.talentpipe.common.exception.AccountNotVerifiedException;
import com.talentpipe.security.TimingEqualizer;
import org.springframework.beans.factory.annotation.Autowired;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The candidate module's authentication API — the seam the auth module talks
 * to instead of reaching into candidate repositories.
 *
 * <p>Every password comparison happens inside this class, so the candidate
 * password hash never crosses a module boundary. Callers receive
 * {@link CandidateProfile} only.</p>
 */
@Service
public class CandidateAuthService {

    private static final Logger log = LoggerFactory.getLogger(CandidateAuthService.class);

    private final CandidateRepository candidateRepository;
    private final CandidateVerificationService verificationService;
    private final CandidateLoginAttemptService loginAttempts;
    private final PasswordEncoder passwordEncoder;
    private final TimingEqualizer timingEqualizer;

    @Autowired
    public CandidateAuthService(CandidateRepository candidateRepository,
                                CandidateVerificationService verificationService,
                                CandidateLoginAttemptService loginAttempts,
                                PasswordEncoder passwordEncoder,
                                TimingEqualizer timingEqualizer) {
        this.candidateRepository = candidateRepository;
        this.verificationService = verificationService;
        this.loginAttempts = loginAttempts;
        this.passwordEncoder = passwordEncoder;
        this.timingEqualizer = timingEqualizer;
    }

    public CandidateAuthService(CandidateRepository candidateRepository,
                                CandidateVerificationService verificationService,
                                CandidateLoginAttemptService loginAttempts,
                                PasswordEncoder passwordEncoder) {
        this(candidateRepository, verificationService, loginAttempts, passwordEncoder, null);
    }

    /**
     * Verifies candidate credentials, applying lockout and verification gating.
     *
     * @return the profile on success; {@link Optional#empty()} when this email
     *         is not a candidate at all OR the password is wrong — the caller
     *         turns both into the same generic 401
     * @throws AccountLockedException      if the account is temporarily locked
     * @throws AccountNotVerifiedException if the email has not been verified
     */
    @Transactional
    public Optional<CandidateProfile> authenticate(String email, String rawPassword) {
        Optional<Candidate> candidateOpt = candidateRepository.findByEmail(normalizeEmail(email));
        if (candidateOpt.isEmpty()) {
            equalizeTiming(rawPassword);
            return Optional.empty();
        }

        Candidate candidate = candidateOpt.get();
        Instant now = Instant.now();
        if (candidate.isLocked(now)) {
            equalizeTiming(rawPassword);
            return Optional.empty();
        }

        if (!passwordEncoder.matches(rawPassword, candidate.getPasswordHash())) {
            loginAttempts.recordFailure(candidate.getId());
            return Optional.empty();
        }

        return admit(candidate);
    }

    /**
     * Checks a password against the candidate account for this email without
     * acting on the result — for a sign-in that must first see whether the
     * same credentials also fit a company account. The caller follows up with
     * {@link #recordFailedSignIn} or {@link #completeSignIn}.
     *
     * <p>A locked account is reported as locked and its password is not
     * checked, so the lock cannot be worked around by guessing here. A
     * disabled account is reported as no account: it can never be signed
     * in to.</p>
     */
    @Transactional(readOnly = true)
    public CandidateCredentialCheck checkCredentials(String email, String rawPassword) {
        Optional<Candidate> candidateOpt = candidateRepository.findByEmail(normalizeEmail(email))
                .filter(candidate -> candidate.getStatus() != UserStatus.DISABLED);
        if (candidateOpt.isEmpty()) {
            return CandidateCredentialCheck.NONE;
        }

        Candidate candidate = candidateOpt.get();
        if (candidate.isLocked(Instant.now())) {
            return CandidateCredentialCheck.locked(candidate.getId(), candidate.getLockedUntil());
        }
        return CandidateCredentialCheck.checked(candidate.getId(),
                passwordEncoder.matches(rawPassword, candidate.getPasswordHash()));
    }

    /** Counts a wrong password found by {@link #checkCredentials} towards the lock. */
    public void recordFailedSignIn(UUID candidateId) {
        loginAttempts.recordFailure(candidateId);
    }

    /**
     * Signs in a candidate whose password was already checked by
     * {@link #checkCredentials}, applying the same lock and verification gates
     * as {@link #authenticate}. The state is read again: it may have changed
     * since the check, which is up to two minutes earlier when the person
     * first had to choose between accounts.
     *
     * @return the profile; empty when the account is gone or disabled
     * @throws AccountLockedException      if the account is temporarily locked
     * @throws AccountNotVerifiedException if the email has not been verified
     */
    @Transactional
    public Optional<CandidateProfile> completeSignIn(UUID candidateId) {
        Optional<Candidate> candidateOpt = candidateRepository.findById(candidateId);
        if (candidateOpt.isEmpty()) {
            return Optional.empty();
        }

        Candidate candidate = candidateOpt.get();
        Instant now = Instant.now();
        if (candidate.isLocked(now)) {
            return Optional.empty();
        }
        return admit(candidate);
    }

    private void equalizeTiming(String rawPassword) {
        if (timingEqualizer != null) {
            timingEqualizer.equalize(rawPassword);
        }
    }

    /** Profile lookup by id — used for token refresh and {@code /auth/me}. */
    @Transactional(readOnly = true)
    public Optional<CandidateProfile> findById(UUID candidateId) {
        return candidateRepository.findById(candidateId).map(CandidateAuthService::toProfile);
    }

    /** Profile lookup by email — used by the global password-reset flow. */
    @Transactional(readOnly = true)
    public Optional<CandidateProfile> findByEmail(String email) {
        return candidateRepository.findByEmail(normalizeEmail(email)).map(CandidateAuthService::toProfile);
    }

    /** True when the id belongs to a candidate rather than a company user. */
    @Transactional(readOnly = true)
    public boolean exists(UUID candidateId) {
        return candidateRepository.existsById(candidateId);
    }

    /**
     * Sets a new password (hashing happens here, inside the module) and clears
     * any lockout — a successful reset is proof of ownership.
     */
    @Transactional
    public void updatePassword(UUID candidateId, String rawPassword) {
        candidateRepository.findById(candidateId).ifPresent(candidate -> {
            candidate.setPasswordHash(passwordEncoder.encode(rawPassword));
            candidate.registerSuccessfulLogin();
            log.info("Password updated for candidate {}", candidateId);
        });
    }

    /** Re-issues a verification email if the candidate is still pending. */
    @Transactional
    public void resendVerification(String email) {
        candidateRepository.findByEmail(normalizeEmail(email))
                .filter(candidate -> candidate.getStatus() == UserStatus.PENDING_VERIFICATION)
                .ifPresent(verificationService::issueAndSend);
    }

    // ------------------------------------------------------------------ util

    /**
     * The gates after a correct password: an unverified account is refused
     * with the reason, a disabled one generically, and anything else is
     * signed in with its failure count cleared.
     */
    private Optional<CandidateProfile> admit(Candidate candidate) {
        if (candidate.getStatus() == UserStatus.PENDING_VERIFICATION) {
            // Credentials were correct, so naming the real reason leaks nothing.
            throw new AccountNotVerifiedException(
                    "Your email address is not verified yet. Check your inbox for the "
                            + "verification link, or request a new one.");
        }
        if (candidate.getStatus() != UserStatus.ACTIVE) {
            return Optional.empty(); // DISABLED — stays a generic 401
        }

        loginAttempts.recordSuccess(candidate.getId());
        return Optional.of(toProfile(candidate));
    }

    /** Splits a full name once, so every consumer renders it identically. */
    static CandidateProfile toProfile(Candidate candidate) {
        String fullName = candidate.getFullName();
        String firstName = fullName;
        String lastName = "";
        int lastSpace = fullName.lastIndexOf(' ');
        if (lastSpace > 0) {
            firstName = fullName.substring(0, lastSpace).trim();
            lastName = fullName.substring(lastSpace).trim();
        }
        return new CandidateProfile(
                candidate.getId(),
                candidate.getEmail(),
                firstName,
                lastName,
                candidate.getStatus().name(),
                candidate.getCreatedAt());
    }

    private static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}

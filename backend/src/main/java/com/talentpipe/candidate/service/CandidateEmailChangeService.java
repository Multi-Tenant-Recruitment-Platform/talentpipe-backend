package com.talentpipe.candidate.service;

import com.talentpipe.auth.entity.UserStatus;
import com.talentpipe.candidate.entity.Candidate;
import com.talentpipe.candidate.entity.CandidateEmailChangeToken;
import com.talentpipe.candidate.repository.CandidateEmailChangeTokenRepository;
import com.talentpipe.candidate.repository.CandidateRepository;
import com.talentpipe.common.exception.DuplicateResourceException;
import com.talentpipe.common.exception.InvalidTokenException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.common.util.SecureTokens;
import com.talentpipe.notification.entity.NotificationType;
import com.talentpipe.notification.event.NotificationRequestedEvent;
import com.talentpipe.security.RefreshTokenRevoker;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Separates verified email mutation from routine profile edits (SRP):
 * requires current-password proof, verifies the new inbox via a single-use
 * 30-minute token, notifies the old address, and revokes active sessions.
 */
@Service
public class CandidateEmailChangeService {

    private static final Logger log = LoggerFactory.getLogger(CandidateEmailChangeService.class);
    private static final Duration TOKEN_TTL = Duration.ofMinutes(30);

    private final CandidateRepository candidateRepository;
    private final CandidateEmailChangeTokenRepository tokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenRevoker refreshTokenRevoker;
    private final ApplicationEventPublisher events;
    private final String frontendBaseUrl;

    public CandidateEmailChangeService(CandidateRepository candidateRepository,
                                       CandidateEmailChangeTokenRepository tokenRepository,
                                       PasswordEncoder passwordEncoder,
                                       RefreshTokenRevoker refreshTokenRevoker,
                                       ApplicationEventPublisher events,
                                       @Value("${talentpipe.app.base-url}") String frontendBaseUrl) {
        this.candidateRepository = candidateRepository;
        this.tokenRepository = tokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.refreshTokenRevoker = refreshTokenRevoker;
        this.events = events;
        this.frontendBaseUrl = frontendBaseUrl;
    }

    @Transactional
    public void requestChange(UUID candidateId, String newEmail, String currentPassword) {
        Candidate candidate = candidateRepository.findById(candidateId)
                .filter(found -> found.getStatus() == UserStatus.ACTIVE)
                .orElseThrow(() -> new ResourceNotFoundException("Candidate profile not found"));
        if (!passwordEncoder.matches(currentPassword, candidate.getPasswordHash())) {
            throw new BadCredentialsException("Invalid credentials");
        }
        String normalized = newEmail.trim().toLowerCase(Locale.ROOT);
        if (normalized.equals(candidate.getEmail())) {
            return;
        }
        if (candidateRepository.existsByEmail(normalized)) {
            throw new DuplicateResourceException("That email address cannot be used.");
        }

        tokenRepository.deleteAllByCandidateId(candidateId);
        String rawToken = SecureTokens.generate();
        tokenRepository.save(new CandidateEmailChangeToken(
                candidateId, normalized, SecureTokens.sha256(rawToken), Instant.now().plus(TOKEN_TTL)));

        String firstName = CandidateAuthService.toProfile(candidate).firstName();
        String link = frontendBaseUrl + "/confirm-email-change?token=" + rawToken;
        events.publishEvent(NotificationRequestedEvent.forCandidate(
                NotificationType.EMAIL_CHANGE, normalized, link, firstName));
        events.publishEvent(NotificationRequestedEvent.forCandidate(
                NotificationType.EMAIL_CHANGE, candidate.getEmail(), "", firstName));
        log.info("Email change requested for candidate {}", candidateId);
    }

    @Transactional
    public void confirmChange(String rawToken) {
        CandidateEmailChangeToken token = tokenRepository.findByTokenHash(SecureTokens.sha256(rawToken))
                .orElseThrow(() -> new InvalidTokenException("Unknown or invalid email change token"));
        Instant now = Instant.now();
        if (token.isExpired(now) || token.isUsed()) {
            throw new InvalidTokenException("Email change token is expired or already used");
        }
        Candidate candidate = candidateRepository.findById(token.getCandidateId())
                .filter(found -> found.getStatus() == UserStatus.ACTIVE)
                .orElseThrow(() -> new InvalidTokenException("Account no longer exists"));
        if (!token.getNewEmail().equals(candidate.getEmail())
                && candidateRepository.existsByEmail(token.getNewEmail())) {
            throw new DuplicateResourceException("That email address is already in use.");
        }

        token.markUsed(now);
        candidate.updateProfile(
                candidate.getFullName(),
                token.getNewEmail(),
                candidate.getIdentityCardNumber(),
                candidate.getContactNumber(),
                candidate.isInTalentPool());
        candidateRepository.save(candidate);
        refreshTokenRevoker.revokeAllForUser(candidate.getId(), now);
        log.info("Email change confirmed for candidate {} - all sessions revoked", candidate.getId());
    }
}

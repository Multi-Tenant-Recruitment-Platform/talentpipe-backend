package com.talentpipe.auth.service;

import com.talentpipe.auth.entity.RefreshToken;
import com.talentpipe.auth.repository.RefreshTokenRepository;
import com.talentpipe.common.exception.InvalidTokenException;
import com.talentpipe.common.util.SecureTokens;
import com.talentpipe.security.JwtTokenProvider;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owns the server-side lifecycle of refresh tokens: issuance (persist SHA-256
 * hash), locked rotation, reuse detection with family revocation, and logout.
 */
@Service
public class RefreshTokenService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);

    private final RefreshTokenRepository refreshTokenRepository;
    private final JwtTokenProvider jwtTokenProvider;
    private final RefreshTokenFamilyRevoker familyRevoker;

    @Autowired
    public RefreshTokenService(RefreshTokenRepository refreshTokenRepository,
                               JwtTokenProvider jwtTokenProvider,
                               RefreshTokenFamilyRevoker familyRevoker) {
        this.refreshTokenRepository = refreshTokenRepository;
        this.jwtTokenProvider = jwtTokenProvider;
        this.familyRevoker = familyRevoker;
    }

    public RefreshTokenService(RefreshTokenRepository refreshTokenRepository,
                               JwtTokenProvider jwtTokenProvider) {
        this(refreshTokenRepository, jwtTokenProvider, null);
    }

    @Transactional
    public String issue(UUID userId) {
        String rawToken = jwtTokenProvider.issueRefreshToken(userId);
        Instant expiresAt = Instant.now().plus(jwtTokenProvider.getRefreshTokenTtl());
        refreshTokenRepository.save(new RefreshToken(userId, SecureTokens.sha256(rawToken), expiresAt));
        return rawToken;
    }

    @Transactional
    public UUID validateAndConsume(String rawToken) {
        UUID userId = jwtTokenProvider.parseRefreshToken(rawToken);
        RefreshToken stored = refreshTokenRepository.findByTokenHash(SecureTokens.sha256(rawToken))
                .orElseThrow(() -> new InvalidTokenException("Unknown refresh token"));
        Instant now = Instant.now();
        if (stored.isRevoked()) {
            log.warn("Refresh token reuse detected for user {}; revoking active token family", stored.getUserId());
            if (familyRevoker != null) {
                familyRevoker.revokeAllForUser(stored.getUserId(), now);
            } else {
                refreshTokenRepository.revokeAllActiveForUser(stored.getUserId(), now);
            }
            throw new InvalidTokenException("Refresh token revoked");
        }
        if (stored.isExpired(now)) {
            throw new InvalidTokenException("Refresh token expired");
        }
        stored.revoke(now);
        return userId;
    }

    @Transactional
    public void revoke(String rawToken, UUID ownerUserId) {
        refreshTokenRepository.findByTokenHash(SecureTokens.sha256(rawToken))
                .filter(token -> token.getUserId().equals(ownerUserId))
                .ifPresent(token -> token.revoke(Instant.now()));
    }
}

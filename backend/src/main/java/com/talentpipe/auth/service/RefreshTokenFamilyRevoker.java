package com.talentpipe.auth.service;

import com.talentpipe.auth.repository.RefreshTokenRepository;
import com.talentpipe.security.RefreshTokenRevoker;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Separate Spring bean so {@code REQUIRES_NEW} executes through the proxy
 * (Sonar S6809), ensuring reuse-detection revocation commits even when the
 * caller throws {@code InvalidTokenException}.
 */
@Service
public class RefreshTokenFamilyRevoker implements RefreshTokenRevoker {

    private final RefreshTokenRepository refreshTokenRepository;

    public RefreshTokenFamilyRevoker(RefreshTokenRepository refreshTokenRepository) {
        this.refreshTokenRepository = refreshTokenRepository;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void revokeAllForUser(UUID userId, Instant now) {
        refreshTokenRepository.revokeAllActiveForUser(userId, now);
    }
}

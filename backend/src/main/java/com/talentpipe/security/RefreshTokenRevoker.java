package com.talentpipe.security;

import java.time.Instant;
import java.util.UUID;

/** Port allowing non-auth modules to revoke all active refresh tokens without importing auth repositories. */
public interface RefreshTokenRevoker {

    void revokeAllForUser(UUID userId, Instant now);
}

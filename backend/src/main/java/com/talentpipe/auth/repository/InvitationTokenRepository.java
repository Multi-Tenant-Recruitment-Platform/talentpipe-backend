package com.talentpipe.auth.repository;

import com.talentpipe.auth.entity.InvitationToken;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** Persistence access for invitation tokens — private to the auth module. */
public interface InvitationTokenRepository extends JpaRepository<InvitationToken, UUID> {

    /** Token lookup by hash (the raw token is never stored). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<InvitationToken> findByTokenHash(String tokenHash);

    /** The invitations of several invitees at once — for the team listing. */
    List<InvitationToken> findAllByUserIdIn(Collection<UUID> userIds);

    /** Clears outstanding tokens before re-issuing, so only one is ever valid. */
    @Modifying
    @Query("DELETE FROM InvitationToken t WHERE t.userId = :userId")
    void deleteAllByUserId(UUID userId);
}

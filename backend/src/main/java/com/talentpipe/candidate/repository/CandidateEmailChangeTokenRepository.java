package com.talentpipe.candidate.repository;

import com.talentpipe.candidate.entity.CandidateEmailChangeToken;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface CandidateEmailChangeTokenRepository extends JpaRepository<CandidateEmailChangeToken, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<CandidateEmailChangeToken> findByTokenHash(String tokenHash);

    @Modifying
    @Query("DELETE FROM CandidateEmailChangeToken t WHERE t.candidateId = :candidateId")
    void deleteAllByCandidateId(UUID candidateId);
}

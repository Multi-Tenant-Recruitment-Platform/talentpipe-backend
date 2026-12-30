package com.talentpipe.candidate.repository;

import com.talentpipe.candidate.entity.CandidateCvDetails;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Persistence operations for structured CV details. */
public interface CandidateCvDetailsRepository extends JpaRepository<CandidateCvDetails, UUID> {

    Optional<CandidateCvDetails> findByCvIdAndCandidateId(UUID cvId, UUID candidateId);

    @Query("""
            SELECT d FROM CandidateCvDetails d
            JOIN CandidateCv cv ON cv.id = d.cvId
            WHERE cv.fileHashSha256 = :fileHash
              AND d.detailsStatus = com.talentpipe.candidate.entity.CvDetailsStatus.EXTRACTED
              AND d.editedByCandidate = false
            ORDER BY d.extractedAt DESC
            """)
    List<CandidateCvDetails> findReusableByFileHash(
            @Param("fileHash") String fileHash, Limit limit);
}

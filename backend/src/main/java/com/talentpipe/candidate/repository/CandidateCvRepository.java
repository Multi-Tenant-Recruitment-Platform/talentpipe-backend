package com.talentpipe.candidate.repository;

import com.talentpipe.candidate.entity.CandidateCv;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Persistence operations for candidate CVs.
 */
public interface CandidateCvRepository extends JpaRepository<CandidateCv, UUID> {

    /** Finds the candidate's currently active CV, if one exists. */
    Optional<CandidateCv> findFirstByCandidateIdAndIsActiveTrue(UUID candidateId);

    /** Finds all CVs for the candidate ordered by upload date. */
    List<CandidateCv> findByCandidateIdOrderByUploadedAtDesc(UUID candidateId);

    /** The id of the candidate's active CV, without loading the CV and its text. */
    @Query("select cv.id from CandidateCv cv where cv.candidateId = :candidateId and cv.isActive = true")
    Optional<UUID> findActiveCvId(@Param("candidateId") UUID candidateId);

    /** A CV with this exact file whose extraction reached one of the given statuses at the given version. */
    Optional<CandidateCv> findFirstByFileHashSha256AndExtractionStatusInAndExtractorVersion(
            String fileHashSha256, Collection<CvExtractionStatus> statuses, String extractorVersion);

    /** The candidate's own copy of this exact file, whether or not it is the active one. */
    Optional<CandidateCv> findFirstByCandidateIdAndFileHashSha256OrderByUploadedAtDesc(
            UUID candidateId, String fileHashSha256);

    /** The ids of the CVs at this extraction status, oldest upload first. */
    @Query("select cv.id from CandidateCv cv where cv.extractionStatus = :status order by cv.uploadedAt, cv.id")
    List<UUID> findIdsByExtractionStatus(@Param("status") CvExtractionStatus status, Limit limit);

    /** Counts all historical CV uploads for the candidate. */
    int countByCandidateId(UUID candidateId);

    /** Lightweight status projection for batch warning lookup (avoids loading extracted_text). */
    @Query("select cv.id as id, cv.extractionStatus as extractionStatus from CandidateCv cv where cv.id in :ids")
    List<CvExtractionStatusView> findExtractionStatusesByIdIn(@Param("ids") Collection<UUID> ids);

    interface CvExtractionStatusView {
        UUID getId();
        CvExtractionStatus getExtractionStatus();
    }
}

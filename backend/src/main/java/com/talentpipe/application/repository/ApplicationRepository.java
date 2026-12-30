package com.talentpipe.application.repository;

import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.entity.ReviewStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ApplicationRepository extends JpaRepository<Application, UUID> {

    boolean existsByCandidateIdAndJobId(UUID candidateId, UUID jobId);

    Optional<Application> findByIdAndCandidateId(UUID id, UUID candidateId);

    Optional<Application> findByIdAndTenantId(UUID id, UUID tenantId);

    List<Application> findAllByCandidateIdOrderByCreatedAtDesc(UUID candidateId);

    List<Application> findAllByTenantIdOrderByCreatedAtDesc(UUID tenantId);

    Page<Application> findByJobIdAndTenantIdOrderByCreatedAtDescIdDesc(
            UUID jobId, UUID tenantId, Pageable pageable);

    Page<Application> findByJobIdAndTenantIdAndStatusOrderByCreatedAtDescIdDesc(
            UUID jobId, UUID tenantId, ApplicationStatus status, Pageable pageable);

    List<Application> findAllByTenantIdAndJobIdInOrderByCreatedAtDesc(UUID tenantId, Collection<UUID> jobIds);

    /** The given applications that belong to this vacancy; always in the same order, so two bulk moves cannot deadlock. */
    List<Application> findAllByIdInAndTenantIdAndJobIdOrderByIdAsc(Collection<UUID> ids, UUID tenantId, UUID jobId);

    /** Pending applications referencing a CV whose extraction finished as unsupported. */
    List<Application> findAllByCvIdAndReviewStatus(UUID cvId, ReviewStatus reviewStatus);
}

package com.talentpipe.application.repository;

import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ApplicationStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ApplicationRepository extends JpaRepository<Application, UUID> {

    boolean existsByCandidateIdAndJobId(UUID candidateId, UUID jobId);

    Optional<Application> findByIdAndCandidateId(UUID id, UUID candidateId);

    Optional<Application> findByIdAndTenantId(UUID id, UUID tenantId);

    List<Application> findAllByCandidateIdOrderByCreatedAtDesc(UUID candidateId);

    List<Application> findAllByTenantIdOrderByCreatedAtDesc(UUID tenantId);

    @Query(value = """
            select a from Application a
            left join ApplicationScore s on s.applicationId = a.id
            where a.jobId = :jobId and a.tenantId = :tenantId
            order by s.overallScore desc nulls last, a.createdAt desc, a.id desc
            """,
            countQuery = """
            select count(a) from Application a
            where a.jobId = :jobId and a.tenantId = :tenantId
            """)
    Page<Application> findJobApplicationsOrderByScore(
            @Param("jobId") UUID jobId,
            @Param("tenantId") UUID tenantId,
            Pageable pageable);

    @Query(value = """
            select a from Application a
            left join ApplicationScore s on s.applicationId = a.id
            where a.jobId = :jobId and a.tenantId = :tenantId and a.status = :status
            order by s.overallScore desc nulls last, a.createdAt desc, a.id desc
            """,
            countQuery = """
            select count(a) from Application a
            where a.jobId = :jobId and a.tenantId = :tenantId and a.status = :status
            """)
    Page<Application> findJobApplicationsByStatusOrderByScore(
            @Param("jobId") UUID jobId,
            @Param("tenantId") UUID tenantId,
            @Param("status") ApplicationStatus status,
            Pageable pageable);

    Page<Application> findByJobIdAndTenantIdOrderByCreatedAtDescIdDesc(
            UUID jobId, UUID tenantId, Pageable pageable);

    Page<Application> findByJobIdAndTenantIdAndStatusOrderByCreatedAtDescIdDesc(
            UUID jobId, UUID tenantId, ApplicationStatus status, Pageable pageable);

    List<Application> findAllByTenantIdAndJobIdInOrderByCreatedAtDesc(UUID tenantId, Collection<UUID> jobIds);

    /** The given applications that belong to this vacancy; always in the same order, so two bulk moves cannot deadlock. */
    List<Application> findAllByIdInAndTenantIdAndJobIdOrderByIdAsc(Collection<UUID> ids, UUID tenantId, UUID jobId);
}

package com.talentpipe.interview.repository;

import com.talentpipe.interview.entity.Interview;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Interviews (V36). Tenant-scoped by the ORM filter for company requests; services also check explicitly. */
public interface InterviewRepository extends JpaRepository<Interview, UUID> {

    Optional<Interview> findByIdAndTenantId(UUID id, UUID tenantId);

    /** Loads one interview for a change so two reschedules/cancellations cannot race. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Interview i where i.id = :id and i.tenantId = :tenantId")
    Optional<Interview> findForUpdate(@Param("id") UUID id, @Param("tenantId") UUID tenantId);

    List<Interview> findAllByApplicationIdOrderByStartAtAscIdAsc(UUID applicationId);

    List<Interview> findAllByApplicationIdInOrderByStartAtAscIdAsc(Collection<UUID> applicationIds);

    List<Interview> findAllByIdInAndTenantIdOrderByStartAtAscIdAsc(Collection<UUID> ids, UUID tenantId);
}

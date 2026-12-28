package com.talentpipe.tenant.repository;

import com.talentpipe.tenant.entity.CompanySuspensionLog;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Platform-admin company status audit records (V43). */
public interface CompanySuspensionLogRepository extends JpaRepository<CompanySuspensionLog, UUID> {

    List<CompanySuspensionLog> findAllByTenantIdOrderByOccurredAtDesc(UUID tenantId);

    List<CompanySuspensionLog> findAllByTenantIdInOrderByOccurredAtDesc(Collection<UUID> tenantIds);
}

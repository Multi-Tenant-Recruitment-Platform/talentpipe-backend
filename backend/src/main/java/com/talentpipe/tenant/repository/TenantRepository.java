package com.talentpipe.tenant.repository;

import com.talentpipe.tenant.entity.Tenant;
import com.talentpipe.tenant.entity.TenantStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Persistence access for tenants — package-private to the tenant module by convention. */
public interface TenantRepository extends JpaRepository<Tenant, UUID> {

    Optional<Tenant> findBySubdomain(String subdomain);

    boolean existsBySubdomain(String subdomain);

    @Query("select t.id from Tenant t where t.status = :status")
    List<UUID> findIdsByStatus(@Param("status") TenantStatus status);
}

package com.talentpipe.tenant.repository;

import com.talentpipe.tenant.entity.Tenant;
import com.talentpipe.tenant.entity.TenantStatus;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Persistence access for tenants — package-private to the tenant module by convention. */
public interface TenantRepository extends JpaRepository<Tenant, UUID> {

    Optional<Tenant> findBySubdomain(String subdomain);

    Optional<Tenant> findBySubdomainAndStatus(String subdomain, TenantStatus status);

    boolean existsBySubdomain(String subdomain);
}

package com.talentpipe.tenant.service;

import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.tenant.entity.Tenant;
import com.talentpipe.tenant.entity.TenantStatus;
import com.talentpipe.tenant.repository.TenantRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Single source of truth enforcing {@link TenantStatus#ACTIVE} across auth,
 * permission resolution, tenant edits, and public career/company APIs.
 */
@Service
public class TenantStatusPolicy {

    private final TenantRepository tenantRepository;

    public TenantStatusPolicy(TenantRepository tenantRepository) {
        this.tenantRepository = tenantRepository;
    }

    @Transactional(readOnly = true)
    public boolean isActive(UUID tenantId) {
        if (tenantId == null) {
            return false;
        }
        return tenantRepository.findById(tenantId)
                .map(TenantStatusPolicy::isActive)
                .orElse(false);
    }

    public static boolean isActive(Tenant tenant) {
        return tenant != null && tenant.getStatus() == TenantStatus.ACTIVE;
    }

    public static void requireEditable(Tenant tenant) {
        if (!isActive(tenant)) {
            throw new BusinessRuleException(
                    "This workspace is not active and cannot be modified.");
        }
    }
}

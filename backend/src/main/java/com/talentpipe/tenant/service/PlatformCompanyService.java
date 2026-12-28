package com.talentpipe.tenant.service;

import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.tenant.dto.CompanySuspensionLogResponse;
import com.talentpipe.tenant.dto.PlatformCompanyResponse;
import com.talentpipe.tenant.entity.CompanySuspensionLog;
import com.talentpipe.tenant.entity.SuspensionAction;
import com.talentpipe.tenant.entity.Tenant;
import com.talentpipe.tenant.entity.TenantStatus;
import com.talentpipe.tenant.repository.CompanySuspensionLogRepository;
import com.talentpipe.tenant.repository.TenantRepository;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Platform-owner controls over companies (S10-BE1.1): list every company,
 * suspend one with a recorded reason, and reactivate it without losing data.
 * Never exposes candidate or member personal data.
 */
@Service
public class PlatformCompanyService {

    private final TenantRepository tenants;
    private final CompanySuspensionLogRepository logs;

    public PlatformCompanyService(TenantRepository tenants, CompanySuspensionLogRepository logs) {
        this.tenants = tenants;
        this.logs = logs;
    }

    @Transactional(readOnly = true)
    public List<PlatformCompanyResponse> list() {
        List<Tenant> all = tenants.findAll(Sort.by(Sort.Direction.ASC, "name"));
        Map<UUID, CompanySuspensionLog> latest = new HashMap<>();
        if (!all.isEmpty()) {
            logs.findAllByTenantIdInOrderByOccurredAtDesc(
                            all.stream().map(Tenant::getId).toList())
                    .forEach(log -> latest.putIfAbsent(log.getTenantId(), log));
        }
        return all.stream().map(tenant -> toResponse(tenant, latest.get(tenant.getId()))).toList();
    }

    @Transactional
    public PlatformCompanyResponse suspend(UUID tenantId, UUID actorId, String reason) {
        Tenant tenant = requireTenant(tenantId);
        if (tenant.getStatus() == TenantStatus.CANCELLED) {
            throw new BusinessRuleException("Cancelled companies cannot be suspended.");
        }
        if (tenant.getStatus() == TenantStatus.SUSPENDED) {
            throw new BusinessRuleException("This company is already suspended.");
        }
        String cleaned = cleanReason(reason);
        Instant now = Instant.now();
        tenant.suspend();
        tenants.saveAndFlush(tenant);
        CompanySuspensionLog log = logs.saveAndFlush(
                new CompanySuspensionLog(tenantId, SuspensionAction.SUSPENDED, cleaned, actorId, now));
        return toResponse(tenant, log);
    }

    @Transactional
    public PlatformCompanyResponse reactivate(UUID tenantId, UUID actorId, String reason) {
        Tenant tenant = requireTenant(tenantId);
        if (tenant.getStatus() != TenantStatus.SUSPENDED) {
            throw new BusinessRuleException("This company is not suspended.");
        }
        String cleaned = cleanReason(reason);
        Instant now = Instant.now();
        tenant.reactivate();
        tenants.saveAndFlush(tenant);
        CompanySuspensionLog log = logs.saveAndFlush(
                new CompanySuspensionLog(tenantId, SuspensionAction.REACTIVATED, cleaned, actorId, now));
        return toResponse(tenant, log);
    }

    @Transactional(readOnly = true)
    public List<CompanySuspensionLogResponse> history(UUID tenantId) {
        requireTenant(tenantId);
        return logs.findAllByTenantIdOrderByOccurredAtDesc(tenantId).stream()
                .map(log -> new CompanySuspensionLogResponse(log.getId(), log.getTenantId(), log.getAction(),
                        log.getReason(), log.getActorUserId(), log.getOccurredAt()))
                .toList();
    }

    private Tenant requireTenant(UUID tenantId) {
        return tenants.findById(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Company not found"));
    }

    private static String cleanReason(String reason) {
        String cleaned = reason == null ? "" : reason.trim();
        if (cleaned.isEmpty()) {
            throw new InvalidRequestException("Give a reason for this action.");
        }
        return cleaned.substring(0, Math.min(cleaned.length(), 500));
    }

    private static PlatformCompanyResponse toResponse(Tenant tenant, CompanySuspensionLog latest) {
        return new PlatformCompanyResponse(
                tenant.getId(), tenant.getName(), tenant.getSubdomain(), tenant.getPlanTier().name(),
                tenant.getStatus().name(), tenant.getCreatedAt(),
                latest == null ? null : latest.getAction().name(),
                latest == null ? null : latest.getReason(),
                latest == null ? null : latest.getOccurredAt(),
                latest == null ? null : latest.getActorUserId());
    }
}

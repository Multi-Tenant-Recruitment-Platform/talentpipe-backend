package com.talentpipe.job.service;

import com.talentpipe.job.dto.VacancyScreeningView;
import com.talentpipe.job.entity.JobVacancy;
import com.talentpipe.tenant.service.TenantService;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Public facade exposing authorized vacancy visibility, effective blind mode,
 * and shortlist thresholds as DTOs so the application module never imports job entities.
 */
@Service
public class JobScreeningFacade {

    private final VacancyAccess vacancyAccess;
    private final TenantService tenantService;

    public JobScreeningFacade(VacancyAccess vacancyAccess, TenantService tenantService) {
        this.vacancyAccess = vacancyAccess;
        this.tenantService = tenantService;
    }

    /**
     * Verifies that the viewer can see the vacancy and resolves its effective
     * blind mode and shortlist thresholds.
     *
     * @throws com.talentpipe.common.exception.ResourceNotFoundException (404) if hidden or absent
     */
    @Transactional(readOnly = true)
    public VacancyScreeningView requireReadableForApplications(VacancyViewer viewer, UUID jobId) {
        JobVacancy vacancy = vacancyAccess.require(viewer, jobId);
        boolean blindModeActive = effectiveBlindMode(viewer.tenantId(), vacancy.isBlindModeEnabled());
        return new VacancyScreeningView(
                vacancy.getId(),
                blindModeActive,
                vacancy.getAutoThreshold(),
                vacancy.getManualThreshold());
    }

    /**
     * Effective blind mode for an authorized vacancy: either the vacancy's own
     * setting or the company-wide blind screening switch turns it on.
     */
    public boolean effectiveBlindMode(UUID tenantId, boolean vacancyBlindModeEnabled) {
        return vacancyBlindModeEnabled || tenantService.getSettings(tenantId).blindScreeningEnabled();
    }
}

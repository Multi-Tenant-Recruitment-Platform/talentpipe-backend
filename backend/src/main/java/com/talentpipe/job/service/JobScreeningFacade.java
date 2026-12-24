package com.talentpipe.job.service;

import com.talentpipe.ai.dto.AiScreeningRequest.CriterionWeight;
import com.talentpipe.job.dto.ScreeningJobContext;
import com.talentpipe.job.dto.ScreeningProfileResponse;
import com.talentpipe.job.dto.VacancyScreeningView;
import com.talentpipe.job.entity.JobVacancy;
import com.talentpipe.job.repository.JobVacancyRepository;
import com.talentpipe.tenant.service.TenantService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Public facade exposing job-module screening context and vacancy authorization
 * as DTOs so the application module never imports job entities.
 */
@Service
public class JobScreeningFacade {

    private final JobVacancyRepository vacancyRepository;
    private final VacancyAccess vacancyAccess;
    private final IdealMatchingService idealMatchingService;
    private final TenantService tenantService;

    public JobScreeningFacade(JobVacancyRepository vacancyRepository,
                              VacancyAccess vacancyAccess,
                              IdealMatchingService idealMatchingService,
                              TenantService tenantService) {
        this.vacancyRepository = vacancyRepository;
        this.vacancyAccess = vacancyAccess;
        this.idealMatchingService = idealMatchingService;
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
        boolean blindModeActive = isBlindModeEffective(vacancy, viewer.tenantId());
        return new VacancyScreeningView(
                vacancy.getId(),
                blindModeActive,
                vacancy.getAutoThreshold(),
                vacancy.getManualThreshold());
    }

    /**
     * Loads the formatted vacancy requirements and weighted criteria (if ideal
     * matching is enabled) for background screening execution.
     */
    @Transactional(readOnly = true)
    public Optional<ScreeningJobContext> loadScreeningContext(UUID jobId, UUID tenantId) {
        return vacancyRepository.findByIdAndTenantId(jobId, tenantId)
                .map(vacancy -> toScreeningJobContext(vacancy, tenantId));
    }

    private ScreeningJobContext toScreeningJobContext(JobVacancy vacancy, UUID tenantId) {
        ScreeningProfileResponse profile = idealMatchingService.buildScreeningProfile(vacancy);
        String formattedDescription = JobDescriptionFormatter.format(profile, vacancy.content());
        List<CriterionWeight> weights = profile.enabled()
                ? profile.criteriaWeights().stream()
                        .map(weight -> new CriterionWeight(weight.name(), weight.weight()))
                        .toList()
                : List.of();
        boolean blindMode = profile.blindMode() || tenantService.getSettings(tenantId).blindScreeningEnabled();
        return new ScreeningJobContext(vacancy.getId(), formattedDescription, weights, blindMode);
    }

    /**
     * Effective blind mode for an authorized vacancy: either the vacancy's own
     * setting or the company-wide blind screening switch turns it on.
     */
    @Transactional(readOnly = true)
    public boolean effectiveBlindMode(UUID tenantId, boolean vacancyBlindModeEnabled) {
        return vacancyBlindModeEnabled || tenantService.getSettings(tenantId).blindScreeningEnabled();
    }

    private boolean isBlindModeEffective(JobVacancy vacancy, UUID tenantId) {
        return effectiveBlindMode(tenantId, vacancy.isBlindModeEnabled());
    }
}

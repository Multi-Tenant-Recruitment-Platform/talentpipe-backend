package com.talentpipe.job.service;

import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.job.entity.JobVacancy;
import com.talentpipe.job.entity.VacancyStatus;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Narrow cross-module gate authorizing CV-to-job matching against a vacancy without
 * exposing the {@link JobVacancy} entity across module boundaries.
 */
@Component
public class VacancyMatchGate {

    public static final String ONLY_PUBLISHED_MATCHABLE =
            "Only published jobs can be compared against CVs.";

    public record MatchableVacancy(UUID vacancyId, UUID tenantId) {
    }

    private final VacancyAccess vacancyAccess;

    public VacancyMatchGate(VacancyAccess vacancyAccess) {
        this.vacancyAccess = vacancyAccess;
    }

    @Transactional(readOnly = true)
    public MatchableVacancy requirePublished(VacancyViewer viewer, UUID vacancyId) {
        JobVacancy vacancy = vacancyAccess.require(viewer, vacancyId);
        if (vacancy.getStatus() != VacancyStatus.PUBLISHED) {
            throw new BusinessRuleException(ONLY_PUBLISHED_MATCHABLE);
        }
        return new MatchableVacancy(vacancy.getId(), vacancy.getTenantId());
    }
}

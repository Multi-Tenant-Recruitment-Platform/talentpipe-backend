package com.talentpipe.job.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.talentpipe.job.dto.VacancyScreeningView;
import com.talentpipe.job.entity.JobVacancy;
import com.talentpipe.tenant.dto.TenantSettingsResponse;
import com.talentpipe.tenant.service.TenantService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class JobScreeningFacadeTest {

    private final VacancyAccess vacancyAccess = mock(VacancyAccess.class);
    private final TenantService tenantService = mock(TenantService.class);
    private final JobScreeningFacade facade = new JobScreeningFacade(vacancyAccess, tenantService);

    @Test
    void requireReadableForApplications_returnsResolvedBlindModeAndThresholds() {
        UUID tenantId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        VacancyViewer viewer = new VacancyViewer(tenantId, UUID.randomUUID(), true);
        JobVacancy vacancy = mock(JobVacancy.class);
        when(vacancy.getId()).thenReturn(jobId);
        when(vacancy.isBlindModeEnabled()).thenReturn(false);
        when(vacancy.getAutoThreshold()).thenReturn(85);
        when(vacancy.getManualThreshold()).thenReturn(60);
        when(vacancyAccess.require(viewer, jobId)).thenReturn(vacancy);
        when(tenantService.getSettings(tenantId)).thenReturn(new TenantSettingsResponse(true, true, false, null));

        VacancyScreeningView view = facade.requireReadableForApplications(viewer, jobId);

        assertThat(view).isEqualTo(new VacancyScreeningView(jobId, true, 85, 60));
    }

    @ParameterizedTest
    @CsvSource({
            "true, false, true",
            "false, true, true",
            "true, true, true",
            "false, false, false"
    })
    void effectiveBlindMode_isOnWhenEitherVacancyOrCompanyTurnsItOn(boolean companyBlind,
                                                                    boolean vacancyBlind,
                                                                    boolean expected) {
        UUID tenantId = UUID.randomUUID();
        when(tenantService.getSettings(tenantId))
                .thenReturn(new TenantSettingsResponse(companyBlind, false, false, null));

        assertThat(facade.effectiveBlindMode(tenantId, vacancyBlind)).isEqualTo(expected);
    }
}

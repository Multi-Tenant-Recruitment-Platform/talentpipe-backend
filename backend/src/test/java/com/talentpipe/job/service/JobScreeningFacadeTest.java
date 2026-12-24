package com.talentpipe.job.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.talentpipe.ai.dto.AiScreeningRequest.CriterionWeight;
import com.talentpipe.job.VacancyFixtures;
import com.talentpipe.job.dto.ScreeningJobContext;
import com.talentpipe.job.dto.ScreeningProfileResponse;
import com.talentpipe.job.dto.VacancyScreeningView;
import com.talentpipe.job.entity.JobVacancy;
import com.talentpipe.job.repository.JobVacancyRepository;
import com.talentpipe.tenant.dto.TenantSettingsResponse;
import com.talentpipe.tenant.service.TenantService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class JobScreeningFacadeTest {

    @Mock private JobVacancyRepository vacancyRepository;
    @Mock private VacancyAccess vacancyAccess;
    @Mock private IdealMatchingService idealMatchingService;
    @Mock private TenantService tenantService;

    private JobScreeningFacade facade;
    private UUID tenantId;
    private UUID jobId;

    @BeforeEach
    void setUp() {
        facade = new JobScreeningFacade(vacancyRepository, vacancyAccess, idealMatchingService, tenantService);
        tenantId = UUID.randomUUID();
        jobId = UUID.randomUUID();
    }

    @Test
    void requireReadable_combinesVacancyAndTenantBlindSettings() {
        VacancyViewer viewer = new VacancyViewer(tenantId, UUID.randomUUID(), true);
        JobVacancy vacancy = VacancyFixtures.publishedOnPipeline(tenantId);
        when(vacancyAccess.require(viewer, jobId)).thenReturn(vacancy);
        when(tenantService.getSettings(tenantId))
                .thenReturn(new TenantSettingsResponse(true, false, false, Instant.now()));

        VacancyScreeningView view = facade.requireReadableForApplications(viewer, jobId);

        assertThat(view.jobId()).isEqualTo(vacancy.getId());
        assertThat(view.blindModeActive()).isTrue();
        assertThat(view.autoThreshold()).isEqualTo(80);
        assertThat(view.manualThreshold()).isEqualTo(70);
    }

    @Test
    void loadScreeningContext_mapsWeightedCriteriaWhenIdealMatchingEnabled() {
        JobVacancy vacancy = VacancyFixtures.publishedOnPipeline(tenantId);
        when(vacancyRepository.findByIdAndTenantId(jobId, tenantId)).thenReturn(Optional.of(vacancy));
        when(idealMatchingService.buildScreeningProfile(vacancy)).thenReturn(new ScreeningProfileResponse(
                vacancy.getId(), true, false, "Backend Engineer", "Summary", "Full JD",
                List.of(new ScreeningProfileResponse.CriterionWeight("Java", 1.0)),
                List.of("Java"), List.of(), List.of("Docker"), 4, "Bachelor’s degree", List.of("CS"), List.of()));
        when(tenantService.getSettings(tenantId))
                .thenReturn(new TenantSettingsResponse(false, true, false, Instant.now()));

        Optional<ScreeningJobContext> context = facade.loadScreeningContext(jobId, tenantId);

        assertThat(context).isPresent();
        assertThat(context.get().criteriaWeights()).containsExactly(new CriterionWeight("Java", 1.0));
        assertThat(context.get().blindMode()).isFalse();
        assertThat(context.get().jobDescription()).contains("Backend Engineer").contains("Docker");
    }

    @Test
    void loadScreeningContext_returnsEmptyWeightsWhenIdealMatchingDisabled() {
        JobVacancy vacancy = VacancyFixtures.publishedOnPipeline(tenantId);
        when(vacancyRepository.findByIdAndTenantId(jobId, tenantId)).thenReturn(Optional.of(vacancy));
        when(idealMatchingService.buildScreeningProfile(vacancy)).thenReturn(new ScreeningProfileResponse(
                vacancy.getId(), false, true, "Backend Engineer", "Summary", "Full JD",
                List.of(), List.of(), List.of(), List.of(), 4, null, List.of(), List.of()));

        Optional<ScreeningJobContext> context = facade.loadScreeningContext(jobId, tenantId);

        assertThat(context).isPresent();
        assertThat(context.get().criteriaWeights()).isEmpty();
        assertThat(context.get().blindMode()).isTrue();
        verifyNoInteractions(tenantService);
    }

    /** Effective blind mode: the vacancy flag combined with the company setting. */
    @Test
    void effectiveBlindMode_isOnWhenEitherTheVacancyOrTheCompanyTurnsItOn() {
        UUID companyId = UUID.randomUUID();
        when(tenantService.getSettings(companyId))
                .thenReturn(new TenantSettingsResponse(true, false, false, Instant.now()));

        assertThat(facade.effectiveBlindMode(companyId, false)).isTrue();
        assertThat(facade.effectiveBlindMode(companyId, true)).isTrue();
    }

    @Test
    void loadScreeningContext_returnsEmptyWhenVacancyMissing() {
        when(vacancyRepository.findByIdAndTenantId(jobId, tenantId)).thenReturn(Optional.empty());

        assertThat(facade.loadScreeningContext(jobId, tenantId)).isEmpty();
    }
}

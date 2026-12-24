package com.talentpipe.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.talentpipe.application.dto.ApplicationListQuery;
import com.talentpipe.application.dto.RecommendationBand;
import com.talentpipe.application.dto.RescoreAcceptedResponse;
import com.talentpipe.application.dto.ScoredApplicationResponse;
import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ApplicationScore;
import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.entity.CriterionScore;
import com.talentpipe.application.entity.ScreeningResult;
import com.talentpipe.application.entity.ScreeningStatus;
import com.talentpipe.application.event.ApplicationRescoreRequestedEvent;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.application.repository.ApplicationScoreRepository;
import com.talentpipe.candidate.dto.ApplicantSummary;
import com.talentpipe.candidate.service.CandidateScreeningFacade;
import com.talentpipe.common.dto.PageResponse;
import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.job.dto.VacancyScreeningView;
import com.talentpipe.job.service.JobScreeningFacade;
import com.talentpipe.job.service.VacancyViewer;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class RecruiterScreeningServiceTest {

    @Mock private ApplicationRepository applicationRepository;
    @Mock private ApplicationScoreRepository scoreRepository;
    @Mock private JobScreeningFacade jobScreeningFacade;
    @Mock private CandidateScreeningFacade candidateScreeningFacade;
    @Mock private ApplicationEventPublisher events;

    private RecruiterScreeningService service;
    private UUID tenantId;
    private UUID userId;
    private UUID jobId;
    private VacancyViewer viewer;

    @BeforeEach
    void setUp() {
        service = new RecruiterScreeningService(
                applicationRepository, scoreRepository, jobScreeningFacade, candidateScreeningFacade, events);
        tenantId = UUID.randomUUID();
        userId = UUID.randomUUID();
        jobId = UUID.randomUUID();
        viewer = new VacancyViewer(tenantId, userId, true);
    }

    @Test
    void listForVacancy_loadsScoresAndCandidatesInBatchAndAppliesBlindMasking() {
        UUID candidateA = UUID.randomUUID();
        UUID candidateB = UUID.randomUUID();
        Application appA = application(candidateA, ApplicationStatus.APPLIED);
        Application appB = application(candidateB, ApplicationStatus.SHORTLISTED);
        ApplicationScore scoreA = ApplicationScore.createScored(
                appA.getId(), tenantId,
                new ScreeningResult(84, "Kasun studied at University of Moratuwa", List.of(), List.of(),
                        List.of(new CriterionScore("Java", 85, "Solid")), "gemini-2.5-flash", "v1", false),
                Instant.now());

        when(jobScreeningFacade.requireReadableForApplications(viewer, jobId))
                .thenReturn(new VacancyScreeningView(jobId, true, 80, 60));
        when(applicationRepository.findJobApplicationsOrderByScore(eq(jobId), eq(tenantId), any()))
                .thenReturn(new PageImpl<>(List.of(appA, appB), PageRequest.of(0, 20), 2));
        when(scoreRepository.findAllByApplicationIdIn(List.of(appA.getId(), appB.getId())))
                .thenReturn(List.of(scoreA));
        when(candidateScreeningFacade.findApplicantSummaries(any()))
                .thenReturn(Map.of(
                        candidateA, new ApplicantSummary(candidateA, "Kasun Perera", "kasun@mail.test"),
                        candidateB, new ApplicantSummary(candidateB, "Nimali Silva", "nimali@mail.test")));

        PageResponse<ScoredApplicationResponse> result =
                service.listForVacancy(viewer, jobId, new ApplicationListQuery("score", null, 0, 20));

        assertThat(result.content()).hasSize(2);
        ScoredApplicationResponse first = result.content().get(0);
        assertThat(first.applicant().name()).startsWith("Anonymous Applicant #");
        assertThat(first.applicant().email()).isNull();
        assertThat(first.screening().recommendationBand()).isEqualTo(RecommendationBand.AUTO_SHORTLIST);
        assertThat(first.screening().summary()).doesNotContain("University of Moratuwa");

        ScoredApplicationResponse second = result.content().get(1);
        // Shortlisting is not Onboard: the identity stays hidden (BR-9).
        assertThat(second.applicant().name()).startsWith("Anonymous Applicant #");
        assertThat(second.applicant().email()).isNull();
        assertThat(second.screening().status()).isNull();
    }

    @Test
    void listForVacancy_supportsNewestSortStatusFilterAndEmptyPageWithoutExtraQueries() {
        when(jobScreeningFacade.requireReadableForApplications(viewer, jobId))
                .thenReturn(new VacancyScreeningView(jobId, false, 80, 60));
        when(applicationRepository.findByJobIdAndTenantIdAndStatusOrderByCreatedAtDescIdDesc(
                eq(jobId), eq(tenantId), eq(ApplicationStatus.IN_REVIEW), any()))
                .thenReturn(Page.empty());

        PageResponse<ScoredApplicationResponse> page = service.listForVacancy(
                viewer, jobId, new ApplicationListQuery("newest", "IN_REVIEW", -2, 500));

        assertThat(page.content()).isEmpty();
        verifyNoInteractions(scoreRepository, candidateScreeningFacade);

        when(applicationRepository.findByJobIdAndTenantIdOrderByCreatedAtDescIdDesc(eq(jobId), eq(tenantId), any()))
                .thenReturn(Page.empty());
        assertThat(service.listForVacancy(viewer, jobId, new ApplicationListQuery("newest", "  ", null, null)).content())
                .isEmpty();

        Application unmatched = application(UUID.randomUUID(), ApplicationStatus.APPLIED);
        ApplicationScore failedScore = ApplicationScore.createFailed(unmatched.getId(), tenantId, "Timed out");
        when(applicationRepository.findJobApplicationsByStatusOrderByScore(
                eq(jobId), eq(tenantId), eq(ApplicationStatus.APPLIED), any()))
                .thenReturn(new PageImpl<>(List.of(unmatched)));
        when(scoreRepository.findAllByApplicationIdIn(List.of(unmatched.getId()))).thenReturn(List.of(failedScore));
        when(candidateScreeningFacade.findApplicantSummaries(any())).thenReturn(Map.of());

        PageResponse<ScoredApplicationResponse> filtered = service.listForVacancy(
                viewer, jobId, new ApplicationListQuery("score", "APPLIED", 0, 10));
        assertThat(filtered.content()).singleElement().satisfies(item -> {
            assertThat(item.applicant().name()).isEqualTo("Unknown Applicant");
            assertThat(item.screening().status()).isEqualTo(ScreeningStatus.SCORING_FAILED);
            assertThat(item.screening().cached()).isNull();
        });

        when(applicationRepository.findJobApplicationsOrderByScore(eq(jobId), eq(tenantId), any()))
                .thenReturn(Page.empty());
        assertThat(service.listForVacancy(viewer, jobId, null).content()).isEmpty();
    }

    @Test
    void listForVacancy_rejectsInvalidSortOrStatus() {
        when(jobScreeningFacade.requireReadableForApplications(viewer, jobId))
                .thenReturn(new VacancyScreeningView(jobId, false, 80, 60));
        ApplicationListQuery badSort = new ApplicationListQuery("drop_table", null, 0, 10);
        ApplicationListQuery badStatus = new ApplicationListQuery("score", "UNKNOWN_STATUS", 0, 10);

        assertThatThrownBy(() -> service.listForVacancy(viewer, jobId, badSort))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> service.listForVacancy(viewer, jobId, badStatus))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void requestRescore_marksScorePendingEvenWhenAutoAiDisabled_andPublishesBypassCacheEvent() {
        Application app = application(UUID.randomUUID(), ApplicationStatus.APPLIED);
        ReflectionTestUtils.setField(app, "cvId", UUID.randomUUID());
        ApplicationScore existing = ApplicationScore.createFailed(app.getId(), tenantId, "Timed out");

        when(applicationRepository.findByIdAndTenantId(app.getId(), tenantId)).thenReturn(Optional.of(app));
        when(jobScreeningFacade.requireReadableForApplications(viewer, jobId))
                .thenReturn(new VacancyScreeningView(jobId, false, 80, 60));
        when(scoreRepository.findByApplicationId(app.getId())).thenReturn(Optional.of(existing));

        RescoreAcceptedResponse response = service.requestRescore(viewer, app.getId());

        assertThat(response.applicationId()).isEqualTo(app.getId());
        assertThat(response.screeningStatus()).isEqualTo(ScreeningStatus.PENDING);
        assertThat(existing.getStatus()).isEqualTo(ScreeningStatus.PENDING);
        verify(scoreRepository).saveAndFlush(existing);
        verify(events).publishEvent(new ApplicationRescoreRequestedEvent(app.getId(), tenantId));
    }

    @Test
    void requestRescore_createsPendingRowWhenAbsentAndEnforcesBusinessGuards() {
        UUID appId = UUID.randomUUID();
        when(applicationRepository.findByIdAndTenantId(appId, tenantId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.requestRescore(viewer, appId))
                .isInstanceOf(ResourceNotFoundException.class);

        Application withdrawn = application(UUID.randomUUID(), ApplicationStatus.WITHDRAWN);
        ReflectionTestUtils.setField(withdrawn, "cvId", UUID.randomUUID());
        UUID withdrawnId = withdrawn.getId();
        when(applicationRepository.findByIdAndTenantId(withdrawnId, tenantId)).thenReturn(Optional.of(withdrawn));
        assertThatThrownBy(() -> service.requestRescore(viewer, withdrawnId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Withdrawn");

        Application noCv = application(UUID.randomUUID(), ApplicationStatus.APPLIED);
        UUID noCvId = noCv.getId();
        when(applicationRepository.findByIdAndTenantId(noCvId, tenantId)).thenReturn(Optional.of(noCv));
        assertThatThrownBy(() -> service.requestRescore(viewer, noCvId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no CV");

        Application unscreenedWithCv = application(UUID.randomUUID(), ApplicationStatus.APPLIED);
        ReflectionTestUtils.setField(unscreenedWithCv, "cvId", UUID.randomUUID());
        when(applicationRepository.findByIdAndTenantId(unscreenedWithCv.getId(), tenantId))
                .thenReturn(Optional.of(unscreenedWithCv));
        when(scoreRepository.findByApplicationId(unscreenedWithCv.getId())).thenReturn(Optional.empty());

        RescoreAcceptedResponse accepted = service.requestRescore(viewer, unscreenedWithCv.getId());

        assertThat(accepted.screeningStatus()).isEqualTo(ScreeningStatus.PENDING);
        verify(scoreRepository).saveAndFlush(any(ApplicationScore.class));
    }

    private Application application(UUID candidateId, ApplicationStatus status) {
        Application app = new Application(jobId, candidateId, tenantId, null);
        ReflectionTestUtils.setField(app, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(app, "createdAt", Instant.now());
        if (status != ApplicationStatus.APPLIED) {
            app.changeStatus(status);
        }
        return app;
    }
}

package com.talentpipe.application.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.application.dto.UpdateApplicationStatusRequest;
import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.event.ApplicationSubmittedEvent;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.auth.entity.User;
import com.talentpipe.auth.entity.UserStatus;
import com.talentpipe.auth.repository.UserRepository;
import com.talentpipe.candidate.repository.CandidateRepository;
import com.talentpipe.candidate.service.CandidateCvService;
import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.ConcurrentUpdateException;
import com.talentpipe.common.exception.DuplicateResourceException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.common.exception.ScorecardRequiredException;
import com.talentpipe.job.dto.VacancyApplicationTarget;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.repository.JobVacancyRepository;
import com.talentpipe.job.service.VacancyAccess;
import com.talentpipe.job.service.VacancyApplicationGate;
import com.talentpipe.notification.event.NotificationRequestedEvent;
import com.talentpipe.pipeline.entity.StageType;
import com.talentpipe.security.Permission;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockMultipartFile;

@ExtendWith(MockitoExtension.class)
class ApplicationServiceTest {

    @Mock private ApplicationRepository applicationRepository;
    @Mock private CandidateRepository candidateRepository;
    @Mock private CandidateCvService candidateCvService;
    @Mock private VacancyApplicationGate vacancyApplicationGate;
    @Mock private JobVacancyRepository vacancyRepository;
    @Mock private VacancyAccess vacancyAccess;
    @Mock private UserRepository userRepository;
    @Mock private ApplicationEventPublisher events;
    @Mock private ApplicationHistoryRecorder history;
    @Mock private RejectionNotifier rejections;
    @Mock private StageScorecards scorecards;

    private ApplicationService service;
    private UUID candidateId;
    private UUID jobId;
    private UUID memberId;

    @BeforeEach
    void setUp() {
        service = new ApplicationService(applicationRepository, candidateRepository, candidateCvService,
                vacancyApplicationGate, vacancyRepository, vacancyAccess, userRepository, events,
                history, rejections, scorecards);
        candidateId = UUID.randomUUID();
        jobId = UUID.randomUUID();
        memberId = UUID.randomUUID();
    }

    @Test
    void submit_rejectsDuplicateBeforeSaving() {
        when(candidateRepository.existsById(candidateId)).thenReturn(true);
        when(vacancyApplicationGate.requireOpen(jobId))
                .thenReturn(new VacancyApplicationTarget(jobId, UUID.randomUUID(), "Backend Engineer"));
        when(applicationRepository.existsByCandidateIdAndJobId(candidateId, jobId)).thenReturn(true);
        String jobSlugOrId = jobId.toString();

        assertThatThrownBy(() -> service.submit(candidateId, jobSlugOrId))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("already applied");
        verify(applicationRepository, never()).save(any(Application.class));
    }

    @Test
    void submit_savesApplicationForPublishedJob() {
        when(candidateRepository.existsById(candidateId)).thenReturn(true);
        when(vacancyApplicationGate.requireOpen(jobId))
                .thenReturn(new VacancyApplicationTarget(jobId, UUID.randomUUID(), "Backend Engineer"));
        when(applicationRepository.existsByCandidateIdAndJobId(candidateId, jobId)).thenReturn(false);
        when(applicationRepository.save(any(Application.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.submit(candidateId, jobId.toString());

        verify(applicationRepository).save(any(Application.class));
    }

    @Test
    void submit_keepsTheCvThatIsActiveNow() {
        UUID activeCv = UUID.randomUUID();
        when(candidateCvService.findActiveCvId(candidateId)).thenReturn(Optional.of(activeCv));

        assertThat(submitted().getCvId()).isEqualTo(activeCv);
    }

    @Test
    void submit_withACvInTheRequest_usesThatOneRatherThanTheProfiles() {
        UUID sent = UUID.randomUUID();
        MockMultipartFile resume = new MockMultipartFile("resume", "cv.pdf", "application/pdf", new byte[] {1});
        when(candidateRepository.existsById(candidateId)).thenReturn(true);
        when(vacancyApplicationGate.requireOpen(jobId))
                .thenReturn(new VacancyApplicationTarget(jobId, UUID.randomUUID(), "Backend Engineer"));
        when(applicationRepository.save(any(Application.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(candidateCvService.storeForApplication(candidateId, resume)).thenReturn(sent);

        service.submit(candidateId, jobId.toString(), resume);

        ArgumentCaptor<Application> saved = ArgumentCaptor.forClass(Application.class);
        verify(applicationRepository).save(saved.capture());
        assertThat(saved.getValue().getCvId()).isEqualTo(sent);
    }

    @Test
    void submit_withoutACv_isStillAccepted() {
        when(candidateCvService.findActiveCvId(candidateId)).thenReturn(Optional.empty());

        assertThat(submitted().getCvId()).isNull();
    }

    @Test
    void submit_publishesSubmittedEventWhenAiScreeningEnabled() {
        when(candidateRepository.existsById(candidateId)).thenReturn(true);
        UUID tenantId = UUID.randomUUID();
        when(vacancyApplicationGate.requireOpen(jobId))
                .thenReturn(new VacancyApplicationTarget(jobId, tenantId, "Backend Engineer", true));
        when(applicationRepository.save(any(Application.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.submit(candidateId, jobId.toString());

        verify(events).publishEvent(any(ApplicationSubmittedEvent.class));
    }

    @Test
    void submit_publishesSubmittedEventWhenAiScreeningDisabled_soHistoryStartsAndManualReviewFollows() {
        submitted();

        verify(events).publishEvent(any(ApplicationSubmittedEvent.class));
    }

    /** Submits a valid application and returns it as it was saved. */
    private Application submitted() {
        when(candidateRepository.existsById(candidateId)).thenReturn(true);
        when(vacancyApplicationGate.requireOpen(jobId))
                .thenReturn(new VacancyApplicationTarget(jobId, UUID.randomUUID(), "Backend Engineer"));
        when(applicationRepository.save(any(Application.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.submit(candidateId, jobId.toString());

        ArgumentCaptor<Application> saved = ArgumentCaptor.forClass(Application.class);
        verify(applicationRepository).save(saved.capture());
        return saved.getValue();
    }

    @Test
    void submit_rejectsUnknownCandidate() {
        when(candidateRepository.existsById(candidateId)).thenReturn(false);

        assertThatThrownBy(() -> service.submit(candidateId, jobId.toString()))
                .isInstanceOf(com.talentpipe.common.exception.ResourceNotFoundException.class)
                .hasMessageContaining("Candidate not found");
    }

    @Test
    void candidateAndTenantListsReturnEmptyWhenNoApplicationsExist() {
        when(applicationRepository.findAllByCandidateIdOrderByCreatedAtDesc(candidateId))
                .thenReturn(List.of());
        when(applicationRepository.findAllByTenantIdOrderByCreatedAtDesc(candidateId))
                .thenReturn(List.of());

        assertThat(service.forCandidate(candidateId)).isEmpty();
        assertThat(service.forTenant(seesAll())).isEmpty();
    }

    @Test
    void forCandidate_batchesCvStatusLookupAndAttachesUnsupportedWarning() {
        UUID readableCvId = UUID.randomUUID();
        UUID scannedCvId = UUID.randomUUID();
        Application readable = new Application(jobId, candidateId, candidateId, readableCvId);
        Application scanned = new Application(UUID.randomUUID(), candidateId, candidateId, scannedCvId);
        when(applicationRepository.findAllByCandidateIdOrderByCreatedAtDesc(candidateId))
                .thenReturn(List.of(readable, scanned));
        when(candidateCvService.findExtractionStatuses(List.of(readableCvId, scannedCvId)))
                .thenReturn(java.util.Map.of(
                        readableCvId, com.talentpipe.candidate.entity.CvExtractionStatus.EXTRACTED,
                        scannedCvId, com.talentpipe.candidate.entity.CvExtractionStatus.EMPTY_OR_SCANNED));

        var responses = service.forCandidate(candidateId);

        verify(candidateCvService).findExtractionStatuses(List.of(readableCvId, scannedCvId));
        assertThat(responses.get(0).cvWarning()).isNull();
        assertThat(responses.get(1).cvWarning()).isNotNull();
        assertThat(responses.get(1).cvWarning().code()).isEqualTo("UNSUPPORTED_CV");
        assertThat(responses.get(1).cvWarning().label()).isEqualTo("Unsupported CV");
    }

    @Test
    void tenantList_withoutViewAll_isOnlyTheVacanciesTheMemberWorksOn() {
        UUID theirVacancy = UUID.randomUUID();
        when(vacancyAccess.vacancyIdsWorkedOnBy(candidateId, memberId)).thenReturn(Set.of(theirVacancy));
        when(applicationRepository.findAllByTenantIdAndJobIdInOrderByCreatedAtDesc(candidateId, Set.of(theirVacancy)))
                .thenReturn(List.of(new Application(theirVacancy, UUID.randomUUID(), candidateId, null)));

        assertThat(service.forTenant(scoped())).extracting("jobId").containsExactly(theirVacancy);
        verify(applicationRepository, never()).findAllByTenantIdOrderByCreatedAtDesc(any());
    }

    @Test
    void tenantList_withoutViewAll_andNoVacancies_isEmptyWithoutAQuery() {
        when(vacancyAccess.vacancyIdsWorkedOnBy(candidateId, memberId)).thenReturn(Set.of());

        assertThat(service.forTenant(scoped())).isEmpty();
        verify(applicationRepository, never()).findAllByTenantIdAndJobIdInOrderByCreatedAtDesc(any(), anyCollection());
        verify(applicationRepository, never()).findAllByTenantIdOrderByCreatedAtDesc(any());
    }

    @Test
    void updateStatus_withoutViewAll_onAVacancyTheyDoNotWorkOn_isNotFound_andChangesNothing() {
        Application application = application();
        when(applicationRepository.findById(jobId)).thenReturn(Optional.of(application));
        when(vacancyAccess.worksOn(candidateId, memberId, jobId)).thenReturn(false);
        UpdateApplicationStatusRequest reject = new UpdateApplicationStatusRequest(ApplicationStatus.REJECTED);
        ApplicantViewer viewer = scoped();

        assertThatThrownBy(() -> service.updateStatus(viewer, jobId, reject))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(application.getStatus()).isEqualTo(ApplicationStatus.APPLIED);
        verify(applicationRepository, never()).save(any(Application.class));
    }

    @Test
    void updateStatus_withoutViewAll_onTheirOwnVacancy_isAllowed() {
        Application application = application();
        when(applicationRepository.findById(jobId)).thenReturn(Optional.of(application));
        when(vacancyAccess.worksOn(candidateId, memberId, jobId)).thenReturn(true);
        when(applicationRepository.save(application)).thenReturn(application);

        assertThat(service.updateStatus(scoped(), jobId,
                new UpdateApplicationStatusRequest(ApplicationStatus.SHORTLISTED)).status())
                .isEqualTo(ApplicationStatus.SHORTLISTED.name());
    }

    @Test
    void updateStatus_onAnotherCompanysApplicant_isNotFound() {
        when(applicationRepository.findById(jobId)).thenReturn(Optional.of(application()));
        ApplicantViewer otherCompany = new ApplicantViewer(UUID.randomUUID(), memberId, true);
        UpdateApplicationStatusRequest reject = new UpdateApplicationStatusRequest(ApplicationStatus.REJECTED);

        assertThatThrownBy(() -> service.updateStatus(otherCompany, jobId, reject))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getRejectsUnknownApplication() {
        when(applicationRepository.findByIdAndCandidateId(jobId, candidateId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getForCandidate(candidateId, jobId))
                .isInstanceOf(com.talentpipe.common.exception.ResourceNotFoundException.class);
    }

    @Test
    void withdrawIsIdempotentForAlreadyWithdrawnApplication() {
        Application application = application();
        application.changeStatus(ApplicationStatus.WITHDRAWN);
        when(applicationRepository.findByIdAndCandidateId(jobId, candidateId))
                .thenReturn(Optional.of(application));

        assertThat(service.withdraw(candidateId, jobId).status())
                .isEqualTo(ApplicationStatus.WITHDRAWN.name());
        verify(applicationRepository, never()).save(application);
    }

    @Test
    void withdrawRejectsRejectedApplication() {
        Application application = application();
        application.changeStatus(ApplicationStatus.REJECTED);
        when(applicationRepository.findByIdAndCandidateId(jobId, candidateId))
                .thenReturn(Optional.of(application));

        assertThatThrownBy(() -> service.withdraw(candidateId, jobId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("cannot be withdrawn");
    }

    @Test
    void withdrawSavesAndNotifiesForActiveApplication() {
        Application application = application();
        when(applicationRepository.findByIdAndCandidateId(jobId, candidateId))
                .thenReturn(Optional.of(application));
        when(applicationRepository.save(application)).thenReturn(application);
        when(userRepository.findActiveMembersHolding(any(), any())).thenReturn(List.of());

        assertThat(service.withdraw(candidateId, jobId).status())
                .isEqualTo(ApplicationStatus.WITHDRAWN.name());
        verify(applicationRepository).save(application);
    }

    @Test
    void withdraw_notifiesTheMembersWhoSeeEveryApplicant_notARoleName() {
        Application application = application();
        when(applicationRepository.findByIdAndCandidateId(jobId, candidateId)).thenReturn(Optional.of(application));
        when(applicationRepository.save(application)).thenReturn(application);
        User recruiter = new User(candidateId, null, null, "recruiter@example.com", "hash", "Rae", "Cruiter",
                UserStatus.ACTIVE);
        when(userRepository.findActiveMembersHolding(candidateId, Permission.Keys.APPLICATIONS_VIEW_ALL))
                .thenReturn(List.of(recruiter));

        service.withdraw(candidateId, jobId);

        ArgumentCaptor<NotificationRequestedEvent> sent = ArgumentCaptor.forClass(NotificationRequestedEvent.class);
        verify(events).publishEvent(sent.capture());
        assertThat(sent.getValue().recipient()).isEqualTo("recruiter@example.com");
    }

    @Test
    void updateStatusRejectsInvalidTransitionsAndUpdatesActiveApplication() {
        Application application = application();
        when(applicationRepository.findById(jobId)).thenReturn(Optional.of(application));
        when(applicationRepository.save(application)).thenReturn(application);
        UpdateApplicationStatusRequest withdrawRequest =
                new UpdateApplicationStatusRequest(ApplicationStatus.WITHDRAWN);
        UpdateApplicationStatusRequest rejectRequest =
                new UpdateApplicationStatusRequest(ApplicationStatus.REJECTED);
        UpdateApplicationStatusRequest shortlistRequest =
                new UpdateApplicationStatusRequest(ApplicationStatus.SHORTLISTED);

        ApplicantViewer viewer = seesAll();
        assertThatThrownBy(() -> service.updateStatus(viewer, jobId,
                withdrawRequest))
                .isInstanceOf(BusinessRuleException.class);

        application.changeStatus(ApplicationStatus.WITHDRAWN);
        assertThatThrownBy(() -> service.updateStatus(viewer, jobId,
                rejectRequest))
                .isInstanceOf(BusinessRuleException.class);

        application.changeStatus(ApplicationStatus.APPLIED);
        assertThat(service.updateStatus(viewer, jobId, shortlistRequest).status())
                .isEqualTo(ApplicationStatus.SHORTLISTED.name());
    }

    private Application stored(ApplicationStatus status) {
        Application application = application();
        application.changeStatus(status);
        when(applicationRepository.findById(jobId)).thenReturn(Optional.of(application));
        return application;
    }

    @Test
    void rejecting_tellsTheCandidate_once() {
        Application application = stored(ApplicationStatus.APPLIED);
        when(applicationRepository.save(application)).thenReturn(application);
        UpdateApplicationStatusRequest reject = new UpdateApplicationStatusRequest(ApplicationStatus.REJECTED);

        service.updateStatus(seesAll(), jobId, reject);
        // A double click, or a retry after a lost response.
        service.updateStatus(seesAll(), jobId, reject);

        verify(rejections).notifyRejected(eq(application), any());
        verify(applicationRepository).save(application);
    }

    @Test
    void shortlisting_movesTheApplicantToTheFirstInterviewStage() {
        Application application = stored(ApplicationStatus.APPLIED);
        when(applicationRepository.save(application)).thenReturn(application);
        UUID interviewStage = UUID.randomUUID();
        JobStage interview = mock(JobStage.class);
        when(interview.getId()).thenReturn(interviewStage);
        when(history.firstStageOfType(jobId, StageType.INTERVIEW)).thenReturn(Optional.of(interview));

        service.updateStatus(seesAll(), jobId, new UpdateApplicationStatusRequest(ApplicationStatus.SHORTLISTED));

        assertThat(application.getCurrentStageId()).isEqualTo(interviewStage);
        verify(rejections, never()).notifyRejected(any(), any());
    }

    /** The rule every other move into an interview round follows (V32). */
    @Test
    void shortlisting_isRefusedWhileTheInterviewHasNoScorecard() {
        Application application = stored(ApplicationStatus.APPLIED);
        JobStage interview = mock(JobStage.class);
        when(history.firstStageOfType(jobId, StageType.INTERVIEW)).thenReturn(Optional.of(interview));
        doThrow(new ScorecardRequiredException(UUID.randomUUID()))
                .when(scorecards).requireDefinedBeforeEntering(interview);
        ApplicantViewer viewer = seesAll();
        UpdateApplicationStatusRequest shortlist = new UpdateApplicationStatusRequest(ApplicationStatus.SHORTLISTED);

        assertThatThrownBy(() -> service.updateStatus(viewer, jobId, shortlist))
                .isInstanceOf(ScorecardRequiredException.class);
        assertThat(application.getStatus()).isEqualTo(ApplicationStatus.APPLIED);
        verify(applicationRepository, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(value = StageType.class, names = {"INTERVIEW", "ONBOARD"})
    void shortlistingSomeoneAlreadyPastScreening_leavesThemWhereTheyAre(StageType type) {
        Application application = stored(ApplicationStatus.IN_REVIEW);
        UUID laterStage = UUID.randomUUID();
        application.moveToInterviewStage(laterStage);
        when(applicationRepository.save(application)).thenReturn(application);
        JobStage current = mock(JobStage.class);
        when(current.getStageType()).thenReturn(type);
        when(history.currentStageOf(application)).thenReturn(Optional.of(current));

        service.updateStatus(seesAll(), jobId, new UpdateApplicationStatusRequest(ApplicationStatus.SHORTLISTED));

        assertThat(application.getCurrentStageId()).isEqualTo(laterStage);
        assertThat(application.getStatus()).isEqualTo(ApplicationStatus.SHORTLISTED);
    }

    @Test
    void aDecisionOnAStaleCopy_isRefused() {
        stored(ApplicationStatus.APPLIED);
        ApplicantViewer viewer = seesAll();
        UpdateApplicationStatusRequest stale = new UpdateApplicationStatusRequest(ApplicationStatus.REJECTED, 7L);

        assertThatThrownBy(() -> service.updateStatus(viewer, jobId, stale))
                .isInstanceOf(ConcurrentUpdateException.class);
        verify(applicationRepository, never()).save(any());
    }

    /** The AI's rejection is a suggestion a person can overrule. */
    @Test
    void anAiRejection_canBeOverruledByShortlisting() {
        Application application = application();
        application.applyScreening(ReviewStatus.REJECTED, UUID.randomUUID());
        when(applicationRepository.findById(jobId)).thenReturn(Optional.of(application));
        when(applicationRepository.save(application)).thenReturn(application);

        service.updateStatus(seesAll(), jobId, new UpdateApplicationStatusRequest(ApplicationStatus.SHORTLISTED));

        assertThat(application.getStatus()).isEqualTo(ApplicationStatus.SHORTLISTED);
        assertThat(application.getReviewStatus()).isEqualTo(ReviewStatus.ADVANCED_BY_RECRUITER);
        assertThat(application.getDecidedBy()).isEqualTo(memberId);
        verify(rejections, never()).notifyRejected(any(), any());
    }

    @ParameterizedTest
    @EnumSource(value = ApplicationStatus.class, names = {"IN_REVIEW", "SHORTLISTED", "REJECTED"})
    void goingBackToApplied_isRefused(ApplicationStatus from) {
        stored(from);
        ApplicantViewer viewer = seesAll();
        UpdateApplicationStatusRequest request = new UpdateApplicationStatusRequest(ApplicationStatus.APPLIED);

        assertThatThrownBy(() -> service.updateStatus(viewer, jobId, request))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("cannot be changed to");
        verify(applicationRepository, never()).save(any());
    }

    /** Fixture applications belong to the tenant {@code candidateId}, to vacancy {@code jobId}. */
    private Application application() {
        return new Application(jobId, candidateId, candidateId, null);
    }

    /** A member of the fixture tenant whose role holds applications.view.all. */
    private ApplicantViewer seesAll() {
        return new ApplicantViewer(candidateId, memberId, true);
    }

    /** A member of the fixture tenant who sees only applicants to vacancies they work on. */
    private ApplicantViewer scoped() {
        return new ApplicantViewer(candidateId, memberId, false);
    }
}

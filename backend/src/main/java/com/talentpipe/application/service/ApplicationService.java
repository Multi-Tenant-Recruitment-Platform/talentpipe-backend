package com.talentpipe.application.service;

import com.talentpipe.application.dto.ApplicationResponse;
import com.talentpipe.application.dto.UpdateApplicationStatusRequest;
import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.event.ApplicationStatusChangedEvent;
import com.talentpipe.application.event.ApplicationSubmittedEvent;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.auth.entity.User;
import com.talentpipe.auth.repository.UserRepository;
import com.talentpipe.candidate.dto.CvWarningResponse;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.repository.CandidateRepository;
import com.talentpipe.candidate.service.CandidateCvService;
import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.ConcurrentUpdateException;
import com.talentpipe.common.exception.DuplicateResourceException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.job.dto.VacancyApplicationTarget;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.entity.JobVacancy;
import com.talentpipe.job.mapper.JobSlug;
import com.talentpipe.job.repository.JobVacancyRepository;
import com.talentpipe.job.service.VacancyAccess;
import com.talentpipe.job.service.VacancyApplicationGate;
import com.talentpipe.notification.entity.NotificationType;
import com.talentpipe.notification.event.NotificationRequestedEvent;
import com.talentpipe.pipeline.entity.StageType;
import com.talentpipe.security.Permission;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
public class ApplicationService {

    private static final String APPLICATION_NOT_FOUND = "Application not found";

    private final ApplicationRepository applicationRepository;
    private final CandidateRepository candidateRepository;
    private final CandidateCvService candidateCvService;
    private final VacancyApplicationGate vacancyApplicationGate;
    private final JobVacancyRepository vacancyRepository;
    private final VacancyAccess vacancyAccess;
    private final UserRepository userRepository;
    private final ApplicationEventPublisher events;
    private final ApplicationHistoryRecorder history;
    private final RejectionNotifier rejections;
    private final StageScorecards scorecards;

    public ApplicationService(ApplicationRepository applicationRepository,
                              CandidateRepository candidateRepository,
                              CandidateCvService candidateCvService,
                              VacancyApplicationGate vacancyApplicationGate,
                              JobVacancyRepository vacancyRepository,
                              VacancyAccess vacancyAccess,
                              UserRepository userRepository,
                              ApplicationEventPublisher events,
                              ApplicationHistoryRecorder history,
                              RejectionNotifier rejections,
                              StageScorecards scorecards) {
        this.applicationRepository = applicationRepository;
        this.candidateRepository = candidateRepository;
        this.candidateCvService = candidateCvService;
        this.vacancyApplicationGate = vacancyApplicationGate;
        this.vacancyRepository = vacancyRepository;
        this.vacancyAccess = vacancyAccess;
        this.userRepository = userRepository;
        this.events = events;
        this.history = history;
        this.rejections = rejections;
        this.scorecards = scorecards;
    }

    /** Applies with the CV on the candidate's profile, if there is one. */
    @Transactional
    public ApplicationResponse submit(UUID candidateId, String slugOrId) {
        return submit(candidateId, slugOrId, null);
    }

    /** Applies with the CV sent along, or with the one on the profile when none is. */
    @Transactional
    public ApplicationResponse submit(UUID candidateId, String slugOrId, MultipartFile resume) {
        if (!candidateRepository.existsById(candidateId)) {
            throw new ResourceNotFoundException("Candidate not found");
        }
        UUID jobId = JobSlug.resolveId(slugOrId)
                .orElseThrow(() -> new ResourceNotFoundException("Job not found"));
        VacancyApplicationTarget vacancy = vacancyApplicationGate.requireOpen(jobId);
        if (applicationRepository.existsByCandidateIdAndJobId(candidateId, jobId)) {
            throw new DuplicateResourceException("You have already applied to this job");
        }
        UUID cvId = resume != null
                ? candidateCvService.storeForApplication(candidateId, resume)
                : candidateCvService.findActiveCvId(candidateId).orElse(null);
        Application application = applicationRepository.save(new Application(
                vacancy.vacancyId(), candidateId, vacancy.tenantId(), cvId));
        // Starts its history and, once committed, its screening.
        events.publishEvent(new ApplicationSubmittedEvent(application.getId(), application.getTenantId(),
                application.getJobId()));
        return toResponse(application, vacancy.title(), warningFor(application, CvWarningResponse::forCandidate));
    }

    @Transactional(readOnly = true)
    public List<ApplicationResponse> forCandidate(UUID candidateId) {
        return toResponses(applicationRepository.findAllByCandidateIdOrderByCreatedAtDesc(candidateId),
                CvWarningResponse::forCandidate);
    }

    @Transactional(readOnly = true)
    public ApplicationResponse getForCandidate(UUID candidateId, UUID applicationId) {
        Application application = applicationRepository.findByIdAndCandidateId(applicationId, candidateId)
                .orElseThrow(() -> new ResourceNotFoundException(APPLICATION_NOT_FOUND));
        return toResponse(application, vacancyTitle(application.getJobId()),
                warningFor(application, CvWarningResponse::forCandidate));
    }

    @Transactional
    public ApplicationResponse withdraw(UUID candidateId, UUID applicationId) {
        Application application = applicationRepository.findByIdAndCandidateId(applicationId, candidateId)
                .orElseThrow(() -> new ResourceNotFoundException(APPLICATION_NOT_FOUND));
        if (application.getStatus() == ApplicationStatus.WITHDRAWN) {
            return toResponse(application, vacancyTitle(application.getJobId()),
                    warningFor(application, CvWarningResponse::forCandidate));
        }
        if (application.getStatus() == ApplicationStatus.REJECTED) {
            throw new BusinessRuleException("Rejected applications cannot be withdrawn");
        }
        changeStatus(application, ApplicationStatus.WITHDRAWN, null, application.getCurrentStageId());
        Application saved = applicationRepository.save(application);
        notifyHiringTeam(saved);
        return toResponse(saved, vacancyTitle(saved.getJobId()),
                warningFor(saved, CvWarningResponse::forCandidate));
    }

    /**
     * The company's applicants the viewer may see: all of them with
     * {@code applications.view.all}, otherwise only those who applied to a
     * vacancy the viewer works on (the vacancy rule of ADR-11).
     */
    @Transactional(readOnly = true)
    public List<ApplicationResponse> forTenant(ApplicantViewer viewer) {
        List<Application> applications;
        if (viewer.seesAllApplicants()) {
            applications = applicationRepository.findAllByTenantIdOrderByCreatedAtDesc(viewer.tenantId());
        } else {
            Set<UUID> vacancies = vacancyAccess.vacancyIdsWorkedOnBy(viewer.tenantId(), viewer.userId());
            applications = vacancies.isEmpty()
                    ? List.of()
                    : applicationRepository.findAllByTenantIdAndJobIdInOrderByCreatedAtDesc(viewer.tenantId(), vacancies);
        }
        return toResponses(applications, CvWarningResponse::forRecruiter);
    }

    /**
     * Moves an applicant on. The controller has checked
     * {@code applications.manage}; the applicant must also be one the viewer
     * may see, or the answer is 404, as for another company's applicant. The
     * viewer is recorded in the application's history as the one who made the change.
     * Asking for the status it already has changes nothing; a rejection tells the candidate.
     *
     * @throws com.talentpipe.common.exception.ScorecardRequiredException (422 {@code SCORECARD_REQUIRED})
     *         shortlisting someone into an interview round that has no scorecard yet
     */
    @Transactional
    public ApplicationResponse updateStatus(ApplicantViewer viewer, UUID applicationId,
                                            UpdateApplicationStatusRequest request) {
        Application application = applicationRepository.findById(applicationId)
                .filter(item -> item.getTenantId().equals(viewer.tenantId()))
                .filter(item -> viewer.seesAllApplicants()
                        || vacancyAccess.worksOn(viewer.tenantId(), viewer.userId(), item.getJobId()))
                .orElseThrow(() -> new ResourceNotFoundException(APPLICATION_NOT_FOUND));
        if (request.status() == ApplicationStatus.WITHDRAWN) {
            throw new BusinessRuleException("Only the candidate can withdraw an application.");
        }
        if (application.getStatus() == ApplicationStatus.WITHDRAWN) {
            throw new BusinessRuleException("Withdrawn applications cannot change status.");
        }
        String jobTitle = vacancyTitle(application.getJobId());
        if (application.getStatus() == request.status()) {
            return toResponse(application, jobTitle, warningFor(application, CvWarningResponse::forRecruiter));
        }
        if (request.version() != null && request.version() != application.getVersion()) {
            throw new ConcurrentUpdateException(
                    "Someone else updated this applicant after you opened it. Reload to see the latest version.");
        }
        if (!application.getStatus().canBeChangedByRecruiterTo(request.status())) {
            throw new BusinessRuleException("An application that is " + label(application.getStatus())
                    + " cannot be changed to " + label(request.status()) + ".");
        }
        UUID fromStageId = application.getCurrentStageId();
        if (request.status() == ApplicationStatus.SHORTLISTED) {
            moveToFirstInterview(application);
        }
        changeStatus(application, request.status(), viewer.userId(), fromStageId);
        Application saved = applicationRepository.save(application);
        if (saved.getStatus() == ApplicationStatus.REJECTED) {
            rejections.notifyRejected(saved, jobTitle);
        }
        return toResponse(saved, jobTitle, warningFor(saved, CvWarningResponse::forRecruiter));
    }

    /**
     * Shortlisting sends an applicant on to the first interview round, under the
     * same scorecard rule as every other move into one. Someone already at an
     * interview or beyond stays where they are.
     */
    private void moveToFirstInterview(Application application) {
        boolean pastScreening = history.currentStageOf(application)
                .map(JobStage::getStageType)
                .filter(type -> type == StageType.INTERVIEW || type == StageType.ONBOARD)
                .isPresent();
        if (pastScreening) {
            return;
        }
        history.firstStageOfType(application.getJobId(), StageType.INTERVIEW).ifPresent(interview -> {
            scorecards.requireDefinedBeforeEntering(interview);
            application.moveToInterviewStage(interview.getId());
        });
    }

    private static String label(ApplicationStatus status) {
        return status.name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    /** Changes the status and announces it, so the history records the change in this transaction. */
    private void changeStatus(Application application, ApplicationStatus status, UUID actorUserId,
                              UUID fromStageId) {
        ReviewStatus fromReviewStatus = application.getReviewStatus();
        Instant at = Instant.now();
        application.changeStatus(status, actorUserId, at);
        events.publishEvent(new ApplicationStatusChangedEvent(application.getId(), fromStageId, fromReviewStatus,
                status, actorUserId, at));
    }

    /** Tells the active members who see every applicant (by default the Owner and Recruiter roles). */
    private void notifyHiringTeam(Application application) {
        List<User> recipients = userRepository.findActiveMembersHolding(
                application.getTenantId(), Permission.APPLICATIONS_VIEW_ALL.key());
        for (User recipient : recipients) {
            events.publishEvent(NotificationRequestedEvent.forUser(
                    NotificationType.APPLICATION_WITHDRAWN,
                    application.getTenantId(), recipient.getId(), recipient.getEmail(), "",
                    recipient.getFirstName() + " " + recipient.getLastName()));
        }
    }

    private String vacancyTitle(UUID vacancyId) {
        return vacancyRepository.findById(vacancyId).map(JobVacancy::getTitle).orElse(null);
    }

    private List<ApplicationResponse> toResponses(List<Application> applications,
                                                  Function<CvExtractionStatus, CvWarningResponse> warningFactory) {
        if (applications.isEmpty()) {
            return List.of();
        }
        List<UUID> cvIds = applications.stream()
                .map(Application::getCvId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<UUID, CvExtractionStatus> statuses = candidateCvService.findExtractionStatuses(cvIds);
        return applications.stream()
                .map(application -> toResponse(
                        application,
                        vacancyTitle(application.getJobId()),
                        application.getCvId() == null
                                ? null
                                : warningFactory.apply(statuses.get(application.getCvId()))))
                .toList();
    }

    private CvWarningResponse warningFor(Application application,
                                         Function<CvExtractionStatus, CvWarningResponse> warningFactory) {
        UUID cvId = application.getCvId();
        if (cvId == null) {
            return null;
        }
        return warningFactory.apply(candidateCvService.findExtractionStatuses(List.of(cvId)).get(cvId));
    }

    private ApplicationResponse toResponse(Application application, String jobTitle, CvWarningResponse cvWarning) {
        JobStage stage = history.currentStageOf(application).orElse(null);
        return new ApplicationResponse(application.getId(), application.getJobId(), application.getCandidateId(),
                application.getTenantId(), jobTitle, application.getStatus().name(),
                application.getCreatedAt(), application.getUpdatedAt(), application.getWithdrawnAt(),
                application.getCurrentStageId(), stage == null ? null : stage.getName(),
                stage == null ? null : stage.getStageType().name(), cvWarning);
    }
}

package com.talentpipe.interview.service;

import com.talentpipe.application.dto.HistoryOrigin;
import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ApplicationStageEvent;
import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.entity.StageEventType;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.application.repository.ApplicationStageEventRepository;
import com.talentpipe.application.screening.BlindMode;
import com.talentpipe.application.service.ApplicantViewer;
import com.talentpipe.application.service.RejectionNotifier;
import com.talentpipe.auth.dto.MemberSummary;
import com.talentpipe.auth.service.UserDirectoryService;
import com.talentpipe.candidate.entity.Candidate;
import com.talentpipe.candidate.repository.CandidateRepository;
import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.DuplicateResourceException;
import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.common.time.ClockConfig;
import com.talentpipe.common.util.HtmlSanitizer;
import com.talentpipe.interview.dto.CandidateInterviewResponse;
import com.talentpipe.interview.dto.InterviewFeedbackRequest;
import com.talentpipe.interview.dto.InterviewFeedbackResponse;
import com.talentpipe.interview.dto.InterviewFeedbackScoreResponse;
import com.talentpipe.interview.dto.InterviewFeedbackSummary;
import com.talentpipe.interview.dto.InterviewHistoryEntry;
import com.talentpipe.interview.dto.InterviewResponse;
import com.talentpipe.interview.dto.InterviewerInterviewResponse;
import com.talentpipe.interview.dto.PanelMemberName;
import com.talentpipe.interview.dto.RescheduleInterviewRequest;
import com.talentpipe.interview.dto.ScheduleInterviewRequest;
import com.talentpipe.interview.entity.Interview;
import com.talentpipe.interview.entity.InterviewAction;
import com.talentpipe.interview.entity.InterviewFeedback;
import com.talentpipe.interview.entity.InterviewFeedbackScore;
import com.talentpipe.interview.entity.InterviewHistory;
import com.talentpipe.interview.entity.InterviewLocationType;
import com.talentpipe.interview.entity.InterviewPanelMember;
import com.talentpipe.interview.entity.InterviewResultOutcome;
import com.talentpipe.interview.entity.InterviewStatus;
import com.talentpipe.interview.event.InterviewChangedEvent;
import com.talentpipe.interview.event.InterviewFeedbackSubmittedEvent;
import com.talentpipe.interview.repository.InterviewFeedbackRepository;
import com.talentpipe.interview.repository.InterviewFeedbackScoreRepository;
import com.talentpipe.interview.repository.InterviewHistoryRepository;
import com.talentpipe.interview.repository.InterviewPanelMemberRepository;
import com.talentpipe.interview.repository.InterviewRepository;
import com.talentpipe.job.entity.InterviewScorecard;
import com.talentpipe.job.entity.InterviewScorecardCriterion;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.entity.JobStageInterviewer;
import com.talentpipe.job.entity.JobVacancy;
import com.talentpipe.job.entity.VacancyStatus;
import com.talentpipe.job.repository.InterviewScorecardCriterionRepository;
import com.talentpipe.job.repository.InterviewScorecardRepository;
import com.talentpipe.job.repository.JobStageInterviewerRepository;
import com.talentpipe.job.repository.JobStageRepository;
import com.talentpipe.job.repository.JobVacancyRepository;
import com.talentpipe.job.service.JobScreeningFacade;
import com.talentpipe.job.service.VacancyAccess;
import com.talentpipe.pipeline.entity.StageType;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URISyntaxException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Interview scheduling and feedback (S9-FS1.1 / S9-FS2.1).
 *
 * <p>All writes are company-scoped through the signed-in principal. A company
 * member may only see applications to vacancies they work on (the same rule as
 * the applicant dashboard). Candidates and interviewers list only their own
 * interviews through the dedicated read paths.</p>
 */
@Service
public class InterviewService {

    static final String APPLICATION_NOT_FOUND = "Application not found";
    static final String INTERVIEW_NOT_FOUND = "Interview not found";
    static final String STAGE_NOT_FOUND = "Stage not found";
    private static final int DEFAULT_DURATION_MINUTES = 60;
    private static final int MAX_NOTES = 4000;
    private static final String NOT_IN_INTERVIEW_STAGE =
            "Interviews can only be scheduled for candidates in an interview stage.";

    private final InterviewRepository interviews;
    private final InterviewPanelMemberRepository panelMembers;
    private final InterviewHistoryRepository histories;
    private final InterviewFeedbackRepository feedbacks;
    private final InterviewFeedbackScoreRepository feedbackScores;
    private final ApplicationRepository applications;
    private final ApplicationStageEventRepository stageEvents;
    private final JobStageRepository stages;
    private final JobStageInterviewerRepository stagePanelMembers;
    private final JobVacancyRepository vacancies;
    private final VacancyAccess vacancyAccess;
    private final JobScreeningFacade screeningFacade;
    private final InterviewScorecardRepository scorecards;
    private final InterviewScorecardCriterionRepository criteria;
    private final UserDirectoryService userDirectory;
    private final CandidateRepository candidates;
    private final RejectionNotifier rejectionNotifier;
    private final HtmlSanitizer htmlSanitizer;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    @SuppressWarnings("java:S107") // the scheduling and feedback read model touches these collaborators once each
    public InterviewService(InterviewRepository interviews,
                            InterviewPanelMemberRepository panelMembers,
                            InterviewHistoryRepository histories,
                            InterviewFeedbackRepository feedbacks,
                            InterviewFeedbackScoreRepository feedbackScores,
                            ApplicationRepository applications,
                            ApplicationStageEventRepository stageEvents,
                            JobStageRepository stages,
                            JobStageInterviewerRepository stagePanelMembers,
                            JobVacancyRepository vacancies,
                            VacancyAccess vacancyAccess,
                            JobScreeningFacade screeningFacade,
                            InterviewScorecardRepository scorecards,
                            InterviewScorecardCriterionRepository criteria,
                            UserDirectoryService userDirectory,
                            CandidateRepository candidates,
                            RejectionNotifier rejectionNotifier,
                            HtmlSanitizer htmlSanitizer,
                            NamedParameterJdbcTemplate jdbc,
                            Clock clock,
                            ApplicationEventPublisher events) {
        this.interviews = interviews;
        this.panelMembers = panelMembers;
        this.histories = histories;
        this.feedbacks = feedbacks;
        this.feedbackScores = feedbackScores;
        this.applications = applications;
        this.stageEvents = stageEvents;
        this.stages = stages;
        this.stagePanelMembers = stagePanelMembers;
        this.vacancies = vacancies;
        this.vacancyAccess = vacancyAccess;
        this.screeningFacade = screeningFacade;
        this.scorecards = scorecards;
        this.criteria = criteria;
        this.userDirectory = userDirectory;
        this.candidates = candidates;
        this.rejectionNotifier = rejectionNotifier;
        this.htmlSanitizer = htmlSanitizer;
        this.jdbc = jdbc;
        this.clock = clock;
        this.events = events;
    }

    // --------------------------------------------------------------- writes

    @Transactional
    public InterviewResponse schedule(ApplicantViewer viewer, UUID actorId, UUID applicationId,
                                      ScheduleInterviewRequest request) {
        Application application = requireVisibleApplication(viewer, applicationId);
        JobVacancy vacancy = requireVacancy(application.getTenantId(), application.getJobId());
        requireVacancyInterviewable(vacancy);
        if (!application.isInTheRunning()) {
            throw new BusinessRuleException("A rejected or withdrawn candidate cannot be scheduled for an interview.");
        }
        List<JobStage> pipeline = stages.findAllByJobIdOrderByPositionAsc(application.getJobId());
        JobStage current = pipeline.stream()
                .filter(stage -> stage.getId().equals(application.getCurrentStageId()))
                .findFirst().orElse(null);
        if (current == null || current.getStageType() != StageType.INTERVIEW) {
            throw new BusinessRuleException(NOT_IN_INTERVIEW_STAGE);
        }
        JobStage round = pipeline.stream()
                .filter(stage -> stage.getId().equals(request.stageId()))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException(STAGE_NOT_FOUND));
        if (round.getStageType() != StageType.INTERVIEW) {
            throw new BusinessRuleException("Choose an interview round of this vacancy.");
        }

        List<UUID> chosen = distinct(request.panelUserIds());
        requireConfiguredPanel(round, chosen);
        Schedule schedule = scheduleOf(request.date(), request.time(), request.timeZone(),
                request.durationMinutes(), request.locationType(), request.location());
        requireNoDoubleBooking(viewer.tenantId(), chosen, schedule.startAt(), schedule.endAt(), null);

        Instant now = clock.instant();
        Interview interview = new Interview(viewer.tenantId(), application.getId(), application.getJobId(),
                round.getId(), schedule.startAt(), schedule.endAt(), schedule.timeZone(),
                request.locationType(), schedule.location(), actorId);
        interviews.saveAndFlush(interview);
        savePanel(interview, chosen);
        histories.save(new InterviewHistory(viewer.tenantId(), interview.getId(), InterviewAction.SCHEDULED,
                actorId, Map.of(), stateOf(interview, chosen), now));
        announce(interview, application, InterviewAction.SCHEDULED, List.of(), chosen, actorId);
        return describe(interview, viewer.userId());
    }

    @Transactional
    public InterviewResponse reschedule(ApplicantViewer viewer, UUID actorId, UUID interviewId,
                                        RescheduleInterviewRequest request) {
        Interview interview = lockedVisibleInterview(viewer, interviewId);
        JobVacancy vacancy = requireVacancy(viewer.tenantId(), interview.getJobId());
        requireVacancyInterviewable(vacancy);
        if (interview.getStatus() == InterviewStatus.CANCELLED) {
            throw new BusinessRuleException("A cancelled interview cannot be rescheduled.");
        }
        if (interview.hasResult() || !feedbacks.findAllByInterviewId(interviewId).isEmpty()) {
            throw new BusinessRuleException("Feedback has already been started, so this interview cannot be rescheduled.");
        }
        JobStage round = stages.findById(interview.getJobStageId())
                .filter(stage -> stage.getTenantId().equals(viewer.tenantId()))
                .orElseThrow(() -> new ResourceNotFoundException(STAGE_NOT_FOUND));
        List<UUID> chosen = distinct(request.panelUserIds());
        requireConfiguredPanel(round, chosen);
        Schedule schedule = scheduleOf(request.date(), request.time(), request.timeZone(),
                request.durationMinutes(), request.locationType(), request.location());
        requireNoDoubleBooking(viewer.tenantId(), chosen, schedule.startAt(), schedule.endAt(), interviewId);

        List<UUID> beforePanel = panelIds(interviewId);
        Map<String, Object> previous = stateOf(interview, beforePanel);
        Instant now = clock.instant();
        updatePanel(interview, chosen);
        interview.reschedule(schedule.startAt(), schedule.endAt(), schedule.timeZone(),
                request.locationType(), schedule.location());
        interviews.saveAndFlush(interview);
        histories.save(new InterviewHistory(viewer.tenantId(), interviewId, InterviewAction.RESCHEDULED,
                actorId, previous, stateOf(interview, chosen), now));
        announce(interview, requireApplication(interview.getApplicationId()), InterviewAction.RESCHEDULED,
                beforePanel, chosen, actorId);
        return describe(interview, viewer.userId());
    }

    @Transactional
    public InterviewResponse cancel(ApplicantViewer viewer, UUID actorId, UUID interviewId) {
        Interview interview = lockedVisibleInterview(viewer, interviewId);
        if (interview.getStatus() == InterviewStatus.CANCELLED) {
            return describe(interview, viewer.userId());
        }
        if (interview.hasResult()) {
            throw new BusinessRuleException("Feedback has already been recorded, so this interview cannot be cancelled.");
        }
        List<UUID> panel = panelIds(interviewId);
        Map<String, Object> previous = stateOf(interview, panel);
        Instant now = clock.instant();
        interview.cancel(actorId, now);
        interviews.saveAndFlush(interview);
        histories.save(new InterviewHistory(viewer.tenantId(), interviewId, InterviewAction.CANCELLED,
                actorId, previous, stateOf(interview, panel), now));
        announce(interview, requireApplication(interview.getApplicationId()), InterviewAction.CANCELLED,
                panel, panel, actorId);
        return describe(interview, viewer.userId());
    }

    @Transactional
    public InterviewResponse submitFeedback(ApplicantViewer viewer, UUID actorId, UUID interviewId,
                                            InterviewFeedbackRequest request) {
        Interview interview = interviews.findForUpdate(interviewId, viewer.tenantId())
                .orElseThrow(() -> new ResourceNotFoundException(INTERVIEW_NOT_FOUND));
        if (!panelMembers.existsByInterviewIdAndUserId(interviewId, actorId)) {
            throw new AccessDeniedException("Only interview panellists can submit feedback.");
        }
        if (interview.getStatus() == InterviewStatus.CANCELLED) {
            throw new BusinessRuleException("A cancelled interview cannot receive feedback.");
        }
        if (feedbacks.existsByInterviewIdAndInterviewerUserId(interviewId, actorId)) {
            throw new DuplicateResourceException("Feedback has already been submitted for this interview.");
        }
        if (interview.hasResult()) {
            throw new BusinessRuleException("Feedback for this interview is already complete.");
        }
        Application application = applications.findByIdAndTenantId(interview.getApplicationId(), viewer.tenantId())
                .orElseThrow(() -> new ResourceNotFoundException(APPLICATION_NOT_FOUND));
        JobStage round = stages.findById(interview.getJobStageId())
                .filter(stage -> stage.getTenantId().equals(viewer.tenantId()))
                .orElseThrow(() -> new ResourceNotFoundException(STAGE_NOT_FOUND));
        JobVacancy vacancy = requireVacancy(viewer.tenantId(), interview.getJobId());
        InterviewScorecard scorecard = scorecards.findByJobStageId(round.getId())
                .orElseThrow(() -> new BusinessRuleException("This interview round has no scorecard."));
        List<InterviewScorecardCriterion> expected = criteria.findAllByScorecardIdOrderByPositionAsc(scorecard.getId());
        Map<UUID, Integer> submitted = validateScores(expected, request.scores());

        Instant now = clock.instant();
        InterviewFeedback feedback = feedbacks.saveAndFlush(new InterviewFeedback(viewer.tenantId(), interviewId,
                actorId, request.recommendation(), sanitizeNotes(request.notes()), now));
        List<InterviewFeedbackScore> scoreRows = new ArrayList<>();
        for (int position = 0; position < expected.size(); position++) {
            InterviewScorecardCriterion criterion = expected.get(position);
            scoreRows.add(new InterviewFeedbackScore(viewer.tenantId(), feedback.getId(), criterion.getId(),
                    criterion.getName(), position, submitted.get(criterion.getId())));
        }
        feedbackScores.saveAllAndFlush(scoreRows);
        events.publishEvent(new InterviewFeedbackSubmittedEvent(viewer.tenantId(), interviewId, actorId));

        int panelCount = panelMembers.findAllByInterviewIdOrderByAddedAtAscUserIdAsc(interviewId).size();
        int submittedCount = feedbacks.findAllByInterviewId(interviewId).size();
        if (panelCount > 0 && submittedCount == panelCount && !interview.hasResult()) {
            finalizeResult(interview, application, vacancy, round, actorId, now);
        }
        return describe(interview, viewer.userId());
    }

    // ---------------------------------------------------------------- reads

    @Transactional(readOnly = true)
    public List<InterviewResponse> listForApplication(ApplicantViewer viewer, UUID applicationId) {
        Application application = requireVisibleApplication(viewer, applicationId);
        List<Interview> found = interviews.findAllByApplicationIdOrderByStartAtAscIdAsc(application.getId());
        return describeAll(found, viewer.userId());
    }

    @Transactional(readOnly = true)
    public InterviewResponse detail(ApplicantViewer viewer, UUID interviewId) {
        Interview interview = interviews.findByIdAndTenantId(interviewId, viewer.tenantId())
                .orElseThrow(() -> new ResourceNotFoundException(INTERVIEW_NOT_FOUND));
        if (!canSeeApplication(viewer, requireApplication(interview.getApplicationId()))) {
            throw new ResourceNotFoundException(INTERVIEW_NOT_FOUND);
        }
        return describe(interview, viewer.userId());
    }

    /** The signed-in company member's own interviews, as an interviewer. */
    @Transactional(readOnly = true)
    public List<InterviewerInterviewResponse> mineForInterviewer(UUID userId, UUID tenantId) {
        List<UUID> interviewIds = panelMembers.findAllByUserIdAndTenantIdOrderByAddedAtAsc(userId, tenantId).stream()
                .map(InterviewPanelMember::getInterviewId)
                .toList();
        if (interviewIds.isEmpty()) {
            return List.of();
        }
        List<Interview> found = interviews.findAllByIdInAndTenantIdOrderByStartAtAscIdAsc(interviewIds, tenantId);
        if (found.isEmpty()) {
            return List.of();
        }
        Map<UUID, Application> apps = applications.findAllById(found.stream()
                        .map(Interview::getApplicationId).collect(Collectors.toSet())).stream()
                .filter(app -> app.getTenantId().equals(tenantId))
                .collect(Collectors.toMap(Application::getId, Function.identity()));
        Map<UUID, JobVacancy> vacancyById = vacancies.findAllById(found.stream()
                        .map(Interview::getJobId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(JobVacancy::getId, Function.identity()));
        Map<UUID, JobStage> stageById = stages.findAllById(found.stream()
                        .map(Interview::getJobStageId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(JobStage::getId, Function.identity()));
        Map<UUID, Candidate> candidateById = candidates.findAllById(apps.values().stream()
                        .map(Application::getCandidateId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Candidate::getId, Function.identity()));
        Map<UUID, List<InterviewFeedback>> feedbackByInterview = feedbacks
                .findAllByInterviewIdIn(interviewIds).stream()
                .collect(Collectors.groupingBy(InterviewFeedback::getInterviewId));

        Map<UUID, List<JobStage>> pipelineByJob = new HashMap<>();
        List<InterviewerInterviewResponse> result = new ArrayList<>();
        for (Interview interview : found) {
            Application app = apps.get(interview.getApplicationId());
            JobVacancy vacancy = vacancyById.get(interview.getJobId());
            JobStage round = stageById.get(interview.getJobStageId());
            if (app == null || vacancy == null || round == null) {
                continue;
            }
            List<JobStage> pipeline = pipelineByJob.computeIfAbsent(interview.getJobId(),
                    stages::findAllByJobIdOrderByPositionAsc);
            String candidateName = candidateNameForInterviewer(tenantId, vacancy, app, pipeline, candidateById);
            List<InterviewFeedback> rows = feedbackByInterview.getOrDefault(interview.getId(), List.of());
            boolean submittedByMe = rows.stream().anyMatch(row -> row.getInterviewerUserId().equals(userId));
            int panelCount = panelMembers.findAllByInterviewIdOrderByAddedAtAscUserIdAsc(interview.getId()).size();
            result.add(new InterviewerInterviewResponse(
                    interview.getId(), interview.getApplicationId(), interview.getJobId(), vacancy.getTitle(),
                    candidateName, round.getId(), round.getName(), round.getPosition(), round.getBenchmark(),
                    interview.getStartAt(), interview.getEndAt(),
                    localDate(interview), localTime(interview),
                    durationMinutes(interview), interview.getTimeZone(), interview.getLocationType(),
                    interview.getLocation(), interview.getStatus(), submittedByMe,
                    panelCount > 0 && rows.size() >= panelCount, interview.getResultOutcome()));
        }
        return result;
    }

    /** The signed-in candidate's own interviews. Never includes scores, notes or results. */
    @Transactional(readOnly = true)
    public List<CandidateInterviewResponse> mineForCandidate(UUID candidateId) {
        List<Application> ownApps = applications.findAllByCandidateIdOrderByCreatedAtDesc(candidateId);
        if (ownApps.isEmpty()) {
            return List.of();
        }
        Map<UUID, Application> apps = ownApps.stream()
                .collect(Collectors.toMap(Application::getId, Function.identity()));
        List<Interview> found = interviews.findAllByApplicationIdInOrderByStartAtAscIdAsc(apps.keySet());
        Map<UUID, JobStage> stageById = stages.findAllById(found.stream()
                        .map(Interview::getJobStageId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(JobStage::getId, Function.identity()));
        List<CandidateInterviewResponse> result = new ArrayList<>();
        for (Interview interview : found) {
            Application app = apps.get(interview.getApplicationId());
            JobStage round = stageById.get(interview.getJobStageId());
            if (app == null || round == null) {
                continue;
            }
            String jobTitle = vacancies.findById(interview.getJobId()).map(JobVacancy::getTitle).orElse(null);
            List<UUID> panel = panelIds(interview.getId());
            Map<UUID, MemberSummary> people = userDirectory.describe(interview.getTenantId(), panel);
            List<PanelMemberName> panelNames = panel.stream()
                    .map(people::get)
                    .filter(Objects::nonNull)
                    .map(person -> new PanelMemberName(person.id(), fullName(person)))
                    .toList();
            result.add(new CandidateInterviewResponse(
                    interview.getId(), interview.getApplicationId(), interview.getJobId(), jobTitle,
                    round.getId(), round.getName(), round.getPosition(),
                    interview.getStartAt(), interview.getEndAt(),
                    localDate(interview), localTime(interview), durationMinutes(interview),
                    interview.getTimeZone(), interview.getLocationType(), interview.getLocation(),
                    interview.getStatus(), interview.getUpdatedAt(), panelNames));
        }
        return result;
    }

    // ------------------------------------------------------------- internals

    private void announce(Interview interview, Application application, InterviewAction action,
                          List<UUID> panelBefore, List<UUID> panel, UUID actorId) {
        events.publishEvent(new InterviewChangedEvent(interview.getTenantId(), interview.getId(),
                application.getId(), application.getCandidateId(), action, panelBefore, panel, actorId));
    }

    private void finalizeResult(Interview interview, Application application, JobVacancy vacancy, JobStage round,
                                UUID actorId, Instant now) {
        List<InterviewFeedback> all = feedbacks.findAllByInterviewId(interview.getId());
        List<UUID> feedbackIds = all.stream().map(InterviewFeedback::getId).toList();
        List<InterviewFeedbackScore> allScores =
                feedbackScores.findAllByFeedbackIdInOrderByFeedbackIdAscPositionAsc(feedbackIds);
        long total = allScores.stream().mapToLong(InterviewFeedbackScore::getScore).sum();
        int count = allScores.size();
        BigDecimal average = count == 0
                ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.valueOf(total * 10L)
                        .divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP);
        int passMark = round.getBenchmark() == null ? 0 : round.getBenchmark();
        InterviewResultOutcome outcome = average.compareTo(BigDecimal.valueOf(passMark)) >= 0
                ? InterviewResultOutcome.PASSED
                : InterviewResultOutcome.BELOW_PASS_MARK;
        interview.recordResult(average, outcome, now);
        interviews.saveAndFlush(interview);

        UUID fromStageId = application.getCurrentStageId();
        ReviewStatus fromReview = application.getReviewStatus();
        String reason = String.format(Locale.ROOT,
                "Interview feedback average %.2f / 100 %s the pass mark of %d.",
                average, outcome == InterviewResultOutcome.PASSED ? "met" : "was below", passMark);
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("interviewId", interview.getId().toString());
        metadata.put("averageScore", average);
        metadata.put("passMark", passMark);
        metadata.put("outcome", outcome.name());
        if (outcome == InterviewResultOutcome.BELOW_PASS_MARK && application.isInTheRunning()) {
            application.changeStatus(ApplicationStatus.REJECTED, actorId, now);
            applications.saveAndFlush(application);
            stageEvents.save(ApplicationStageEvent.of(application, StageEventType.INTERVIEW_RESULT,
                    fromStageId, fromReview, actorId, reason, metadata, now));
            rejectionNotifier.notifyRejected(application, vacancy.getTitle());
        } else {
            stageEvents.save(ApplicationStageEvent.of(application, StageEventType.INTERVIEW_RESULT,
                    fromStageId, fromReview, actorId, reason, metadata, now));
        }
    }

    private Interview lockedVisibleInterview(ApplicantViewer viewer, UUID interviewId) {
        Interview interview = interviews.findForUpdate(interviewId, viewer.tenantId())
                .orElseThrow(() -> new ResourceNotFoundException(INTERVIEW_NOT_FOUND));
        Application application = requireApplication(interview.getApplicationId());
        if (!application.getTenantId().equals(viewer.tenantId()) || !canSeeApplication(viewer, application)) {
            throw new ResourceNotFoundException(INTERVIEW_NOT_FOUND);
        }
        return interview;
    }

    private Application requireVisibleApplication(ApplicantViewer viewer, UUID applicationId) {
        Application application = requireApplication(applicationId);
        if (!canSeeApplication(viewer, application)) {
            throw new ResourceNotFoundException(APPLICATION_NOT_FOUND);
        }
        return application;
    }

    private Application requireApplication(UUID applicationId) {
        return applications.findById(applicationId)
                .orElseThrow(() -> new ResourceNotFoundException(APPLICATION_NOT_FOUND));
    }

    private boolean canSeeApplication(ApplicantViewer viewer, Application application) {
        if (!application.getTenantId().equals(viewer.tenantId())) {
            return false;
        }
        return viewer.seesAllApplicants()
                || vacancyAccess.worksOn(viewer.tenantId(), viewer.userId(), application.getJobId());
    }

    private JobVacancy requireVacancy(UUID tenantId, UUID jobId) {
        return vacancies.findByIdAndTenantId(jobId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Vacancy not found"));
    }

    private static void requireVacancyInterviewable(JobVacancy vacancy) {
        if (vacancy.getStatus() == VacancyStatus.ARCHIVED) {
            throw new BusinessRuleException("This vacancy is archived, so interviews cannot be changed.");
        }
    }

    private void requireConfiguredPanel(JobStage round, List<UUID> chosen) {
        Set<UUID> configured = stagePanelMembers.findAllByJobStageIdOrderByAddedAtAscUserIdAsc(round.getId()).stream()
                .map(JobStageInterviewer::getUserId)
                .collect(Collectors.toSet());
        if (configured.isEmpty() || !configured.containsAll(chosen)) {
            throw new BusinessRuleException("Choose interviewers from this round's configured panel.");
        }
        Set<UUID> active = userDirectory.activeStaffAmong(round.getTenantId(), chosen);
        if (!active.containsAll(chosen)) {
            throw new BusinessRuleException("Everyone on the interview panel must be an active member of your workspace.");
        }
    }

    private void requireNoDoubleBooking(UUID tenantId, List<UUID> chosen, Instant start, Instant end,
                                        UUID excludeInterviewId) {
        List<UUID> conflicts = panelMembers.findConflictingInterviewIds(chosen, tenantId, start, end,
                InterviewStatus.CANCELLED).stream()
                .filter(id -> !Objects.equals(id, excludeInterviewId))
                .toList();
        if (conflicts.isEmpty()) {
            return;
        }
        List<InterviewPanelMember> rows = panelMembers.findAllByInterviewIdInOrderByAddedAtAscUserIdAsc(conflicts);
        UUID culprit = rows.stream()
                .map(InterviewPanelMember::getUserId)
                .filter(chosen::contains)
                .findFirst()
                .orElse(chosen.get(0));
        String name = userDirectory.describe(tenantId, List.of(culprit)).values().stream()
                .findFirst()
                .map(InterviewService::fullName)
                .orElse("This interviewer");
        throw new DuplicateResourceException(name + " is already booked for another interview at that time.");
    }

    private void savePanel(Interview interview, List<UUID> chosen) {
        List<InterviewPanelMember> rows = chosen.stream()
                .map(userId -> new InterviewPanelMember(interview.getId(), userId, interview.getTenantId()))
                .toList();
        panelMembers.saveAllAndFlush(rows);
    }

    private void updatePanel(Interview interview, List<UUID> chosen) {
        List<InterviewPanelMember> existing =
                panelMembers.findAllByInterviewIdOrderByAddedAtAscUserIdAsc(interview.getId());
        Set<UUID> existingIds = existing.stream().map(InterviewPanelMember::getUserId).collect(Collectors.toSet());
        List<InterviewPanelMember> leaving = existing.stream()
                .filter(row -> !chosen.contains(row.getUserId()))
                .toList();
        if (!leaving.isEmpty()) {
            panelMembers.deleteAll(leaving);
            panelMembers.flush();
        }
        List<InterviewPanelMember> joining = chosen.stream()
                .filter(userId -> !existingIds.contains(userId))
                .map(userId -> new InterviewPanelMember(interview.getId(), userId, interview.getTenantId()))
                .toList();
        if (!joining.isEmpty()) {
            panelMembers.saveAllAndFlush(joining);
        }
    }

    private Map<UUID, Integer> validateScores(List<InterviewScorecardCriterion> expected,
                                              List<InterviewFeedbackRequest.CriterionScoreRequest> requested) {
        Map<UUID, Integer> submitted = new LinkedHashMap<>();
        for (InterviewFeedbackRequest.CriterionScoreRequest score : requested) {
            if (submitted.put(score.criterionId(), score.score()) != null) {
                throw new InvalidRequestException("Each scorecard criterion may only be scored once.");
            }
        }
        Set<UUID> expectedIds = expected.stream().map(InterviewScorecardCriterion::getId).collect(Collectors.toSet());
        if (submitted.size() != expectedIds.size() || !expectedIds.containsAll(submitted.keySet())) {
            throw new InvalidRequestException("Score every scorecard criterion.");
        }
        return submitted;
    }

    private String sanitizeNotes(String notes) {
        if (notes == null || notes.isBlank()) {
            return null;
        }
        String cleaned = htmlSanitizer.sanitize(notes).trim();
        if (cleaned.isEmpty()) {
            return null;
        }
        return cleaned.substring(0, Math.min(cleaned.length(), MAX_NOTES));
    }

    private static List<UUID> distinct(List<UUID> ids) {
        return List.copyOf(new LinkedHashSet<>(ids));
    }

    private static Schedule scheduleOf(LocalDate date, LocalTime time, String timeZone,
                                       Integer durationMinutes, InterviewLocationType locationType,
                                       String location) {
        ZoneId zone;
        try {
            zone = ZoneId.of(timeZone.trim());
        } catch (DateTimeException ex) {
            throw new InvalidRequestException("Unknown time zone: " + timeZone);
        }
        Instant start = LocalDateTime.of(date, time).atZone(zone).toInstant();
        int minutes = durationMinutes == null ? DEFAULT_DURATION_MINUTES : durationMinutes;
        Instant end = start.plusSeconds(minutes * 60L);
        String cleaned = location.trim();
        if (locationType == InterviewLocationType.ONLINE) {
            try {
                URI uri = new URI(cleaned);
                if (!Set.of("http", "https").contains(String.valueOf(uri.getScheme()).toLowerCase(Locale.ROOT))
                        || uri.getHost() == null || uri.getHost().isBlank()) {
                    throw new InvalidRequestException("Online interview link must be a valid http(s) URL.");
                }
            } catch (URISyntaxException ex) {
                throw new InvalidRequestException("Online interview link must be a valid http(s) URL.");
            }
        }
        return new Schedule(start, end, zone.getId(), cleaned);
    }

    private Map<String, Object> stateOf(Interview interview, List<UUID> panel) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("stageId", interview.getJobStageId().toString());
        state.put("startAt", interview.getStartAt().toString());
        state.put("endAt", interview.getEndAt().toString());
        state.put("timeZone", interview.getTimeZone());
        state.put("locationType", interview.getLocationType().name());
        state.put("location", interview.getLocation());
        state.put("panelUserIds", panel.stream().map(UUID::toString).toList());
        state.put("status", interview.getStatus().name());
        return state;
    }

    private List<UUID> panelIds(UUID interviewId) {
        return panelMembers.findAllByInterviewIdOrderByAddedAtAscUserIdAsc(interviewId).stream()
                .map(InterviewPanelMember::getUserId)
                .toList();
    }

    private InterviewResponse describe(Interview interview, UUID viewerUserId) {
        List<InterviewResponse> list = describeAll(List.of(interview), viewerUserId);
        return list.get(0);
    }

    private List<InterviewResponse> describeAll(List<Interview> found, UUID viewerUserId) {
        if (found.isEmpty()) {
            return List.of();
        }
        List<UUID> interviewIds = found.stream().map(Interview::getId).toList();
        List<InterviewPanelMember> panelRows =
                panelMembers.findAllByInterviewIdInOrderByAddedAtAscUserIdAsc(interviewIds);
        Map<UUID, List<UUID>> panelByInterview = new HashMap<>();
        Set<UUID> userIds = new HashSet<>();
        for (InterviewPanelMember row : panelRows) {
            panelByInterview.computeIfAbsent(row.getInterviewId(), key -> new ArrayList<>()).add(row.getUserId());
            userIds.add(row.getUserId());
        }
        Map<UUID, JobStage> stageById = stages.findAllById(found.stream()
                        .map(Interview::getJobStageId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(JobStage::getId, Function.identity()));
        List<InterviewHistory> historyRows =
                histories.findAllByInterviewIdInOrderByCreatedAtDescIdDesc(interviewIds);
        Map<UUID, List<InterviewHistory>> historyByInterview = historyRows.stream()
                .collect(Collectors.groupingBy(InterviewHistory::getInterviewId,
                        LinkedHashMap::new, Collectors.toList()));
        for (InterviewHistory row : historyRows) {
            if (row.getActorUserId() != null) {
                userIds.add(row.getActorUserId());
            }
        }
        List<InterviewFeedback> feedbackRows = feedbacks.findAllByInterviewIdIn(interviewIds);
        Map<UUID, List<InterviewFeedback>> feedbackByInterview = feedbackRows.stream()
                .collect(Collectors.groupingBy(InterviewFeedback::getInterviewId));
        for (InterviewFeedback row : feedbackRows) {
            userIds.add(row.getInterviewerUserId());
        }
        for (Interview interview : found) {
            if (interview.getCreatedBy() != null) {
                userIds.add(interview.getCreatedBy());
            }
        }
        Map<UUID, MemberSummary> people = found.isEmpty() ? Map.of()
                : userDirectory.describe(found.get(0).getTenantId(), userIds);
        List<UUID> feedbackIds = feedbackRows.stream().map(InterviewFeedback::getId).toList();
        Map<UUID, List<InterviewFeedbackScore>> scoreByFeedback = feedbackIds.isEmpty() ? Map.of()
                : feedbackScores.findAllByFeedbackIdInOrderByFeedbackIdAscPositionAsc(feedbackIds).stream()
                        .collect(Collectors.groupingBy(InterviewFeedbackScore::getFeedbackId));

        List<InterviewResponse> result = new ArrayList<>();
        for (Interview interview : found) {
            JobStage round = stageById.get(interview.getJobStageId());
            List<UUID> panelIds = panelByInterview.getOrDefault(interview.getId(), List.of());
            List<MemberSummary> panel = panelIds.stream()
                    .map(people::get)
                    .filter(Objects::nonNull)
                    .toList();
            List<InterviewHistoryEntry> history = historyByInterview.getOrDefault(interview.getId(), List.of())
                    .stream()
                    .map(row -> new InterviewHistoryEntry(row.getAction(), row.getCreatedAt(),
                            row.getActorUserId() == null ? null : fullName(people.get(row.getActorUserId())),
                            row.getPreviousState(), row.getNewState()))
                    .toList();
            List<InterviewFeedback> rows = feedbackByInterview.getOrDefault(interview.getId(), List.of());
            List<InterviewFeedbackResponse> feedback = rows.stream()
                    .map(row -> feedbackResponse(row, scoreByFeedback.getOrDefault(row.getId(), List.of()),
                            people.get(row.getInterviewerUserId())))
                    .toList();
            InterviewFeedbackSummary summary = new InterviewFeedbackSummary(
                    rows.size(), panelIds.size(), !panelIds.isEmpty() && rows.size() >= panelIds.size(),
                    interview.getResultAverage(), round == null ? null : round.getBenchmark(),
                    interview.getResultOutcome(), interview.getResultRecordedAt());
            boolean mine = viewerUserId != null && rows.stream()
                    .anyMatch(row -> row.getInterviewerUserId().equals(viewerUserId));
            result.add(new InterviewResponse(
                    interview.getId(), interview.getApplicationId(), interview.getJobId(),
                    interview.getJobStageId(), round == null ? null : round.getName(),
                    round == null ? 0 : round.getPosition(), round == null ? null : round.getBenchmark(),
                    interview.getStartAt(), interview.getEndAt(), localDate(interview), localTime(interview),
                    durationMinutes(interview), interview.getTimeZone(), interview.getLocationType(),
                    interview.getLocation(), interview.getStatus(), interview.getCreatedBy(),
                    interview.getCreatedBy() == null ? null : fullName(people.get(interview.getCreatedBy())),
                    interview.getCreatedAt(), interview.getUpdatedAt(), interview.getCancelledAt(),
                    panel, history, feedback, summary, mine));
        }
        return result;
    }

    private static InterviewFeedbackResponse feedbackResponse(InterviewFeedback row,
                                                              List<InterviewFeedbackScore> scores,
                                                              MemberSummary interviewer) {
        List<InterviewFeedbackScoreResponse> scoreResponses = scores.stream()
                .map(score -> new InterviewFeedbackScoreResponse(score.getCriterionId(), score.getCriterionName(),
                        score.getPosition(), score.getScore()))
                .toList();
        BigDecimal average = scores.isEmpty() ? null
                : BigDecimal.valueOf(scores.stream().mapToLong(InterviewFeedbackScore::getScore).sum() * 10L)
                        .divide(BigDecimal.valueOf(scores.size()), 2, RoundingMode.HALF_UP);
        return new InterviewFeedbackResponse(row.getId(), row.getInterviewerUserId(),
                interviewer == null ? null : fullName(interviewer), row.getRecommendation(), row.getNotes(),
                row.getSubmittedAt(), average, scoreResponses);
    }

    private String candidateNameForInterviewer(UUID tenantId, JobVacancy vacancy, Application application,
                                               List<JobStage> pipeline, Map<UUID, Candidate> candidatesById) {
        StageType stageType = pipeline.stream()
                .filter(stage -> stage.getId().equals(application.getCurrentStageId()))
                .map(JobStage::getStageType)
                .findFirst().orElse(null);
        boolean blind = screeningFacade.effectiveBlindMode(tenantId, vacancy.isBlindModeEnabled());
        if (BlindMode.hidesIdentity(blind, stageType)) {
            return BlindMode.applicantLabel(arrivalNumber(application));
        }
        return candidatesById.containsKey(application.getCandidateId())
                ? candidatesById.get(application.getCandidateId()).getFullName()
                : "Candidate";
    }

    private long arrivalNumber(Application application) {
        Long seq = jdbc.queryForObject("""
                SELECT count(*) FROM applications
                WHERE tenant_id = :tenantId AND job_id = :jobId
                  AND (created_at, id) <= (:createdAt, :id)
                """, new MapSqlParameterSource()
                .addValue("tenantId", application.getTenantId())
                .addValue("jobId", application.getJobId())
                .addValue("createdAt", Timestamp.from(application.getCreatedAt()))
                .addValue("id", application.getId()), Long.class);
        return seq == null ? 1 : seq;
    }

    private static LocalDate localDate(Interview interview) {
        return interview.getStartAt().atZone(ZoneId.of(interview.getTimeZone())).toLocalDate();
    }

    private static LocalTime localTime(Interview interview) {
        return interview.getStartAt().atZone(ZoneId.of(interview.getTimeZone())).toLocalTime()
                .truncatedTo(ChronoUnit.SECONDS);
    }

    private static int durationMinutes(Interview interview) {
        return (int) Duration.between(interview.getStartAt(), interview.getEndAt()).toMinutes();
    }

    private static String fullName(MemberSummary person) {
        if (person == null) {
            return null;
        }
        return (person.firstName() + " " + person.lastName()).trim();
    }

    private record Schedule(Instant startAt, Instant endAt, String timeZone, String location) {
    }
}

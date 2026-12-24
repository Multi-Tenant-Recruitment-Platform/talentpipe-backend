package com.talentpipe.application.service;

import com.talentpipe.application.dto.ApplicationListQuery;
import com.talentpipe.application.dto.RecommendationBand;
import com.talentpipe.application.dto.RescoreAcceptedResponse;
import com.talentpipe.application.dto.ScoredApplicationResponse;
import com.talentpipe.application.dto.ScoredApplicationResponse.ApplicantView;
import com.talentpipe.application.dto.ScoredApplicationResponse.ScreeningDetail;
import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ApplicationScore;
import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.entity.ScreeningStatus;
import com.talentpipe.application.event.ApplicationRescoreRequestedEvent;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.application.repository.ApplicationScoreRepository;
import com.talentpipe.application.screening.BlindApplicationMasker;
import com.talentpipe.candidate.dto.ApplicantSummary;
import com.talentpipe.candidate.service.CandidateScreeningFacade;
import com.talentpipe.common.dto.PageResponse;
import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.job.dto.VacancyScreeningView;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.repository.JobStageRepository;
import com.talentpipe.job.service.JobScreeningFacade;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.pipeline.entity.StageType;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Recruiter-facing application screening operations: paginated sorted listings
 * (with human blind-mode masking) and on-demand manual rescore triggers.
 */
@Service
public class RecruiterScreeningService {

    private static final String SORT_SCORE = "score";
    private static final String SORT_NEWEST = "newest";

    private final ApplicationRepository applicationRepository;
    private final ApplicationScoreRepository scoreRepository;
    private final JobScreeningFacade jobScreeningFacade;
    private final CandidateScreeningFacade candidateScreeningFacade;
    private final JobStageRepository stages;
    private final ApplicationEventPublisher events;

    public RecruiterScreeningService(ApplicationRepository applicationRepository,
                                   ApplicationScoreRepository scoreRepository,
                                   JobScreeningFacade jobScreeningFacade,
                                   CandidateScreeningFacade candidateScreeningFacade,
                                   JobStageRepository stages,
                                   ApplicationEventPublisher events) {
        this.applicationRepository = applicationRepository;
        this.scoreRepository = scoreRepository;
        this.jobScreeningFacade = jobScreeningFacade;
        this.candidateScreeningFacade = candidateScreeningFacade;
        this.stages = stages;
        this.events = events;
    }

    /**
     * Lists a vacancy's applications sorted by whitelisted AI score or submission
     * timestamp without N+1 queries, applying human blind-mode masking when active.
     */
    @Transactional(readOnly = true)
    public PageResponse<ScoredApplicationResponse> listForVacancy(
            VacancyViewer viewer, UUID jobId, ApplicationListQuery query) {
        VacancyScreeningView vacancy = jobScreeningFacade.requireReadableForApplications(viewer, jobId);
        ApplicationListQuery normalizedQuery = query == null
                ? new ApplicationListQuery(null, null, null, null)
                : query;
        String sortKey = validateSort(normalizedQuery.sortOrDefault());
        ApplicationStatus statusFilter = parseStatus(normalizedQuery.status());
        Pageable pageable = PageRequest.of(normalizedQuery.safePage(), normalizedQuery.safeSize());

        Page<Application> page = fetchPage(jobId, viewer.tenantId(), sortKey, statusFilter, pageable);
        if (page.isEmpty()) {
            return new PageResponse<>(
                    List.of(), page.getNumber(), page.getSize(),
                    page.getTotalElements(), page.getTotalPages());
        }

        List<UUID> applicationIds = page.getContent().stream().map(Application::getId).toList();
        Set<UUID> candidateIds = page.getContent().stream().map(Application::getCandidateId).collect(Collectors.toSet());
        Map<UUID, StageType> stageTypes = vacancy.blindModeActive()
                ? stages.findAllByJobIdOrderByPositionAsc(jobId).stream()
                        .collect(Collectors.toMap(JobStage::getId, JobStage::getStageType))
                : Collections.emptyMap();

        Map<UUID, ApplicationScore> scoresByApp = scoreRepository.findAllByApplicationIdIn(applicationIds).stream()
                .collect(Collectors.toMap(ApplicationScore::getApplicationId, Function.identity()));
        Map<UUID, ApplicantSummary> applicantsById = candidateScreeningFacade.findApplicantSummaries(candidateIds);

        Page<ScoredApplicationResponse> mapped = page.map(application -> toScoredResponse(
                application,
                vacancy,
                scoresByApp.get(application.getId()),
                applicantsById.get(application.getCandidateId()),
                stageTypes.get(application.getCurrentStageId())));
        return PageResponse.from(mapped);
    }

    /**
     * Queues a fresh asynchronous AI screening pass (bypassing cache) for one
     * application, failing fast with 422 if withdrawn or lacking a CV.
     */
    @Transactional
    public RescoreAcceptedResponse requestRescore(VacancyViewer viewer, UUID applicationId) {
        Application application = applicationRepository.findByIdAndTenantId(applicationId, viewer.tenantId())
                .orElseThrow(() -> new ResourceNotFoundException("Application not found"));
        jobScreeningFacade.requireReadableForApplications(viewer, application.getJobId());

        if (application.getStatus() == ApplicationStatus.WITHDRAWN) {
            throw new BusinessRuleException("Withdrawn applications cannot be re-screened.");
        }
        if (application.getCvId() == null) {
            throw new BusinessRuleException("Cannot screen an application with no CV attached.");
        }

        ApplicationScore score = scoreRepository.findByApplicationId(applicationId)
                .map(existing -> {
                    existing.markPending();
                    return existing;
                })
                .orElseGet(() -> ApplicationScore.createPending(applicationId, viewer.tenantId()));
        scoreRepository.saveAndFlush(score);
        events.publishEvent(new ApplicationRescoreRequestedEvent(applicationId, viewer.tenantId()));
        return new RescoreAcceptedResponse(applicationId, ScreeningStatus.PENDING);
    }

    private Page<Application> fetchPage(UUID jobId,
                                        UUID tenantId,
                                        String sortKey,
                                        ApplicationStatus statusFilter,
                                        Pageable pageable) {
        if (SORT_NEWEST.equals(sortKey)) {
            return statusFilter == null
                    ? applicationRepository.findByJobIdAndTenantIdOrderByCreatedAtDescIdDesc(jobId, tenantId, pageable)
                    : applicationRepository.findByJobIdAndTenantIdAndStatusOrderByCreatedAtDescIdDesc(
                            jobId, tenantId, statusFilter, pageable);
        }
        return statusFilter == null
                ? applicationRepository.findJobApplicationsOrderByScore(jobId, tenantId, pageable)
                : applicationRepository.findJobApplicationsByStatusOrderByScore(
                        jobId, tenantId, statusFilter, pageable);
    }

    private ScoredApplicationResponse toScoredResponse(Application application,
                                                       VacancyScreeningView vacancy,
                                                       ApplicationScore score,
                                                       ApplicantSummary summary,
                                                       StageType currentStageType) {
        ApplicantView applicant = summary == null
                ? new ApplicantView(application.getCandidateId(), "Unknown Applicant", null)
                : new ApplicantView(summary.id(), summary.fullName(), summary.email());
        ScreeningDetail detail = toScreeningDetail(score, vacancy);
        ScoredApplicationResponse raw = new ScoredApplicationResponse(
                application.getId(),
                application.getJobId(),
                application.getStatus(),
                application.getCreatedAt(),
                applicant,
                detail);
        return BlindApplicationMasker.present(raw, vacancy.blindModeActive(), currentStageType);
    }

    private static ScreeningDetail toScreeningDetail(ApplicationScore score, VacancyScreeningView vacancy) {
        if (score == null) {
            return ScreeningDetail.unscreened();
        }
        RecommendationBand band = RecommendationBand.resolve(
                score.getOverallScore(), vacancy.autoThreshold(), vacancy.manualThreshold());
        return new ScreeningDetail(
                score.getStatus(),
                score.getOverallScore(),
                band,
                score.getSummary(),
                score.getStrengths(),
                score.getGaps(),
                score.getCriterionScores(),
                score.getModelVersion(),
                score.getPromptVersion(),
                score.getStatus() == ScreeningStatus.SCORED ? score.isCached() : null,
                score.getFailureReason(),
                score.getScoredAt());
    }

    private static String validateSort(String sort) {
        String normalized = sort.toLowerCase(Locale.ROOT);
        if (!SORT_SCORE.equals(normalized) && !SORT_NEWEST.equals(normalized)) {
            throw new InvalidRequestException("Invalid sort parameter. Allowed values: score, newest.");
        }
        return normalized;
    }

    private static ApplicationStatus parseStatus(String rawStatus) {
        if (rawStatus == null || rawStatus.isBlank()) {
            return null;
        }
        try {
            return ApplicationStatus.valueOf(rawStatus.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new InvalidRequestException("Invalid application status: " + rawStatus);
        }
    }
}

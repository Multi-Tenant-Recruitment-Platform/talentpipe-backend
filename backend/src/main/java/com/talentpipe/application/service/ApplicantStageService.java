package com.talentpipe.application.service;

import com.talentpipe.application.dto.StageMoveRequest;
import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ApplicationStageEvent;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.entity.StageEventType;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.application.repository.ApplicationStageEventRepository;
import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.ConcurrentUpdateException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.repository.JobStageRepository;
import com.talentpipe.job.service.VacancyAccess;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.pipeline.entity.StageType;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Moves one applicant to another stage of their vacancy's pipeline.
 *
 * <p>Access is the applicant panel's: the application must belong to the
 * caller's company, and its vacancy must be one whose applicants they may see
 * ({@link VacancyAccess} with {@code applications.view.all}, or a vacancy they
 * work on). Anything else answers 404 like a missing application. Nobody
 * enters an interview round until its scorecard is defined (V32), and a
 * rejected or withdrawn application stays where it stopped.</p>
 */
@Service
public class ApplicantStageService {

    private static final String NOT_FOUND = "Application not found";

    private final ApplicationRepository applications;
    private final VacancyAccess vacancyAccess;
    private final JobStageRepository stages;
    private final StageScorecards scorecards;
    private final ApplicationStageEventRepository events;

    public ApplicantStageService(ApplicationRepository applications, VacancyAccess vacancyAccess,
                                 JobStageRepository stages, StageScorecards scorecards,
                                 ApplicationStageEventRepository events) {
        this.applications = applications;
        this.vacancyAccess = vacancyAccess;
        this.stages = stages;
        this.scorecards = scorecards;
        this.events = events;
    }

    /**
     * Moves the application and writes one {@code STAGE_CHANGED} history line in
     * the same transaction. Moving past screening from pending or manual review
     * marks the applicant advanced by the recruiter (shortlisted).
     *
     * @throws ResourceNotFoundException  (404) the application, vacancy visibility, or stage is not the viewer's
     * @throws ConcurrentUpdateException  (409) the application changed since the caller read its version
     * @throws BusinessRuleException      (422) the application was rejected/withdrawn
     * @throws com.talentpipe.common.exception.ScorecardRequiredException (422 {@code SCORECARD_REQUIRED})
     *                                    the target is an interview round without a scorecard
     */
    @Transactional
    public void move(VacancyViewer viewer, UUID actorUserId, UUID applicationId, StageMoveRequest request) {
        Application application = applications.findById(applicationId)
                .filter(found -> found.getTenantId().equals(viewer.tenantId()))
                .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
        try {
            vacancyAccess.require(viewer, application.getJobId());
        } catch (ResourceNotFoundException ex) {
            throw new ResourceNotFoundException(NOT_FOUND);
        }
        JobStage target = stages.findAllByJobIdOrderByPositionAsc(application.getJobId()).stream()
                .filter(stage -> stage.getId().equals(request.stageId()))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Stage not found"));
        if (application.getVersion() != request.version()) {
            throw new ConcurrentUpdateException(
                    "Someone else updated this applicant after you opened it. The latest version is now showing.");
        }
        if (!application.isInTheRunning()) {
            throw new BusinessRuleException("Rejected or withdrawn applications cannot change stage.");
        }
        if (target.getId().equals(application.getCurrentStageId())) {
            // Already there: a safe no-op, no history line for a move that did not happen.
            return;
        }
        scorecards.requireDefinedBeforeEntering(target);

        UUID fromStage = application.getCurrentStageId();
        ReviewStatus fromReview = application.getReviewStatus();
        Instant now = Instant.now();
        application.moveTo(target.getId(), isPastScreening(target), actorUserId, now);
        applications.saveAndFlush(application);
        events.save(ApplicationStageEvent.of(application, StageEventType.STAGE_CHANGED, fromStage, fromReview,
                actorUserId, null, Map.of(), now));
    }

    private static boolean isPastScreening(JobStage stage) {
        return stage.getStageType() == StageType.INTERVIEW || stage.getStageType() == StageType.ONBOARD;
    }
}

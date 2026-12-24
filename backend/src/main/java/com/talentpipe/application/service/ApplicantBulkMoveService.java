package com.talentpipe.application.service;

import com.talentpipe.application.dto.BulkMoveRequest;
import com.talentpipe.application.dto.BulkMoveResponse;
import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ApplicationStageEvent;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.entity.StageEventType;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.application.repository.ApplicationStageEventRepository;
import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.common.exception.ScorecardRequiredException;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.repository.JobStageRepository;
import com.talentpipe.job.service.VacancyAccess;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.pipeline.entity.StageType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Moves several of a vacancy's applicants to one stage: all of them or none.
 *
 * <p>Everything that can refuse the move — access to the vacancy, the stage,
 * its scorecard, every selected application — is checked before anything
 * changes. The changes and their history entries then share one transaction,
 * so a failure while saving, such as someone else deciding on one of the
 * applicants at that moment (409), also moves nobody.</p>
 */
@Service
public class ApplicantBulkMoveService {

    private final VacancyAccess vacancyAccess;
    private final JobStageRepository stages;
    private final StageScorecards scorecards;
    private final ApplicationRepository applications;
    private final ApplicationStageEventRepository events;

    public ApplicantBulkMoveService(VacancyAccess vacancyAccess, JobStageRepository stages,
                                    StageScorecards scorecards, ApplicationRepository applications,
                                    ApplicationStageEventRepository events) {
        this.vacancyAccess = vacancyAccess;
        this.stages = stages;
        this.scorecards = scorecards;
        this.applications = applications;
        this.events = events;
    }

    /**
     * @param actorUserId recorded in each applicant's history as the one who moved them
     * @throws ResourceNotFoundException  (404) the vacancy is not the viewer's to see, or the stage or
     *                                    any application is not this vacancy's
     * @throws ScorecardRequiredException (422) the stage is an interview without a scorecard
     * @throws BusinessRuleException      (422) any of them was rejected or has withdrawn
     */
    @Transactional
    public BulkMoveResponse move(VacancyViewer viewer, UUID actorUserId, UUID jobId, BulkMoveRequest request) {
        vacancyAccess.require(viewer, jobId);
        JobStage stage = stages.findAllByJobIdOrderByPositionAsc(jobId).stream()
                .filter(candidate -> candidate.getId().equals(request.stageId()))
                .findFirst().orElseThrow(() -> new ResourceNotFoundException("Stage not found"));
        if (stage.getStageType() == StageType.INTERVIEW && !scorecards.isDefinedFor(stage)) {
            throw new ScorecardRequiredException(stage.getId());
        }
        List<Application> selected = requireMovable(viewer.tenantId(), jobId, Set.copyOf(request.applicationIds()));

        Instant now = Instant.now();
        List<Application> moved = new ArrayList<>();
        List<ApplicationStageEvent> history = new ArrayList<>();
        List<UUID> alreadyThere = new ArrayList<>();
        for (Application application : selected) {
            UUID fromStage = application.getCurrentStageId();
            if (stage.getId().equals(fromStage)) {
                alreadyThere.add(application.getId());
                continue;
            }
            ReviewStatus fromReview = application.getReviewStatus();
            application.moveTo(stage.getId(), isPastScreening(stage), actorUserId, now);
            moved.add(application);
            history.add(ApplicationStageEvent.of(application, StageEventType.STAGE_CHANGED, fromStage, fromReview,
                    actorUserId, null, Map.of("bulk", true), now));
        }
        // Flushed here so that a lost race surfaces as a 409 before the history is written.
        applications.saveAllAndFlush(moved);
        events.saveAll(history);
        return new BulkMoveResponse(stage.getId(), moved.stream().map(Application::getId).toList(), alreadyThere);
    }

    /** Every selected application, or a refusal if even one is missing or no longer in the running. */
    private List<Application> requireMovable(UUID tenantId, UUID jobId, Set<UUID> ids) {
        List<Application> selected = applications.findAllByIdInAndTenantIdAndJobIdOrderByIdAsc(ids, tenantId, jobId);
        if (selected.size() != ids.size()) {
            throw new ResourceNotFoundException("Application not found");
        }
        long ended = selected.stream().filter(application -> !application.isInTheRunning()).count();
        if (ended > 0) {
            throw new BusinessRuleException("Nobody was moved: " + ended + (ended == 1
                    ? " of the selected candidates was rejected or has withdrawn."
                    : " of the selected candidates were rejected or have withdrawn.")
                    + " Remove them from the selection and try again.");
        }
        return selected;
    }

    private static boolean isPastScreening(JobStage stage) {
        return stage.getStageType() == StageType.INTERVIEW || stage.getStageType() == StageType.ONBOARD;
    }
}

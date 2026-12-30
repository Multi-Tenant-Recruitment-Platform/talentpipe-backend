package com.talentpipe.application.service;

import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.entity.ScreeningBands;
import com.talentpipe.application.entity.ScreeningOutcome;
import com.talentpipe.application.entity.StageEventType;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.candidate.dto.CvWarningResponse;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.service.CandidateCvService;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.entity.JobVacancy;
import com.talentpipe.job.repository.JobVacancyRepository;
import com.talentpipe.matching.scoring.ApplicationMatchScoreRepository;
import com.talentpipe.matching.scoring.StoredApplicationScore;
import com.talentpipe.pipeline.entity.StageType;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies automatic threshold decisions (or unsupported-CV manual review) to pending applications.
 * Human decisions and already-screened applications are never overwritten.
 */
@Service
public class ApplicationScreeningService {

    static final String UNSUPPORTED_CV_REASON =
            "Unsupported CV: no readable text after fallback extraction.";

    private final ApplicationRepository applications;
    private final JobVacancyRepository vacancies;
    private final CandidateCvService cvService;
    private final ApplicationMatchScoreRepository matchScores;
    private final ApplicationHistoryRecorder history;
    private final StageScorecards scorecards;

    public ApplicationScreeningService(ApplicationRepository applications,
                                       JobVacancyRepository vacancies,
                                       CandidateCvService cvService,
                                       ApplicationMatchScoreRepository matchScores,
                                       ApplicationHistoryRecorder history,
                                       StageScorecards scorecards) {
        this.applications = applications;
        this.vacancies = vacancies;
        this.cvService = cvService;
        this.matchScores = matchScores;
        this.history = history;
        this.scorecards = scorecards;
    }

    /** Evaluates one pending application inside its own fresh transaction (safe after commit). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void evaluate(UUID applicationId, UUID tenantId) {
        Optional<Application> found = applications.findByIdAndTenantId(applicationId, tenantId)
                .filter(app -> app.getReviewStatus() == ReviewStatus.PENDING_SCREENING);
        if (found.isEmpty()) {
            return;
        }
        Application application = found.get();
        if (isUnsupportedCv(application.getCvId())) {
            routeUnsupportedCvToManualReview(application);
            return;
        }
        Optional<StoredApplicationScore> score = matchScores.findByApplicationId(tenantId, applicationId);
        Optional<JobVacancy> vacancy = vacancies.findById(application.getJobId());
        if (score.isEmpty() || vacancy.isEmpty()) {
            return;
        }
        applyScoreDecision(application, vacancy.get(), score.get());
    }

    private boolean isUnsupportedCv(UUID cvId) {
        if (cvId == null) {
            return false;
        }
        CvExtractionStatus status = cvService.findExtractionStatuses(List.of(cvId)).get(cvId);
        return CvWarningResponse.isUnsupported(status);
    }

    private void routeUnsupportedCvToManualReview(Application application) {
        UUID fromStage = application.getCurrentStageId();
        ReviewStatus fromReview = application.getReviewStatus();
        UUID screeningStageId = stageIdOf(application.getJobId(), StageType.SCREENING);
        if (application.applyScreening(ReviewStatus.MANUAL_REVIEW, screeningStageId)) {
            applications.saveAndFlush(application);
            history.recordScreening(
                    application,
                    StageEventType.SCREENING_SKIPPED,
                    fromStage,
                    fromReview,
                    UNSUPPORTED_CV_REASON,
                    Map.of("reasonCode", CvWarningResponse.UNSUPPORTED_CV_CODE));
        }
    }

    private void applyScoreDecision(Application application, JobVacancy vacancy, StoredApplicationScore stored) {
        ScreeningBands bands = ScreeningBands.of(vacancy);
        ScreeningOutcome outcome = bands.outcomeOf(stored.finalScore());
        TargetStage target = resolveTargetStage(application.getJobId(), outcome);
        UUID fromStage = application.getCurrentStageId();
        ReviewStatus fromReview = application.getReviewStatus();
        if (!application.applyScreening(outcome.reviewStatus(), target.stageId())) {
            return;
        }
        applications.saveAndFlush(application);
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("score", stored.finalScore());
        metadata.put("autoThreshold", bands.auto());
        metadata.put("manualThreshold", bands.manual());
        if (target.heldForScorecard()) {
            metadata.put("heldForScorecard", true);
        }
        history.recordScreening(application, StageEventType.AI_SCREENED, fromStage, fromReview, null, metadata);
    }

    private TargetStage resolveTargetStage(UUID jobId, ScreeningOutcome outcome) {
        UUID screeningStageId = stageIdOf(jobId, StageType.SCREENING);
        if (outcome != ScreeningOutcome.AUTO_ADVANCED) {
            return new TargetStage(screeningStageId, false);
        }
        Optional<JobStage> interview = history.firstStageOfType(jobId, StageType.INTERVIEW);
        if (interview.isEmpty()) {
            return new TargetStage(screeningStageId, false);
        }
        if (scorecards.isDefinedFor(interview.get())) {
            return new TargetStage(interview.get().getId(), false);
        }
        return new TargetStage(screeningStageId, true);
    }

    private UUID stageIdOf(UUID jobId, StageType stageType) {
        return history.firstStageOfType(jobId, stageType)
                .map(JobStage::getId)
                .orElse(null);
    }

    private record TargetStage(UUID stageId, boolean heldForScorecard) {
    }
}

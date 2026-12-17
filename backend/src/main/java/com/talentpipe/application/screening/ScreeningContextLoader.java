package com.talentpipe.application.screening;

import com.talentpipe.application.entity.Application;
import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.repository.ApplicationRepository;
import com.talentpipe.candidate.dto.CandidateCvSnapshot;
import com.talentpipe.candidate.service.CandidateScreeningFacade;
import com.talentpipe.job.dto.ScreeningJobContext;
import com.talentpipe.job.service.JobScreeningFacade;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loads the immutable application, vacancy, and CV snapshots in a short
 * read-only transaction before any external AI service call begins.
 */
@Component
public class ScreeningContextLoader {

    private final ApplicationRepository applicationRepository;
    private final JobScreeningFacade jobScreeningFacade;
    private final CandidateScreeningFacade candidateScreeningFacade;

    public ScreeningContextLoader(ApplicationRepository applicationRepository,
                                  JobScreeningFacade jobScreeningFacade,
                                  CandidateScreeningFacade candidateScreeningFacade) {
        this.applicationRepository = applicationRepository;
        this.jobScreeningFacade = jobScreeningFacade;
        this.candidateScreeningFacade = candidateScreeningFacade;
    }

    /** Immutable snapshot required by the screening orchestrator. */
    public record ScreeningContext(
            UUID applicationId,
            UUID tenantId,
            UUID cvId,
            ScreeningJobContext job,
            CandidateCvSnapshot cv
    ) {
    }

    /**
     * Loads the context for screening, or empty when the application does not
     * exist, was withdrawn, or references a vanished vacancy.
     */
    @Transactional(readOnly = true)
    public Optional<ScreeningContext> load(UUID applicationId) {
        Optional<Application> maybeApp = applicationRepository.findById(applicationId);
        if (maybeApp.isEmpty()) {
            return Optional.empty();
        }
        Application app = maybeApp.get();
        if (app.getStatus() == ApplicationStatus.WITHDRAWN) {
            return Optional.empty();
        }
        Optional<ScreeningJobContext> maybeJob =
                jobScreeningFacade.loadScreeningContext(app.getJobId(), app.getTenantId());
        if (maybeJob.isEmpty()) {
            return Optional.empty();
        }
        CandidateCvSnapshot cv = app.getCvId() == null
                ? null
                : candidateScreeningFacade.findCvForScreening(app.getCvId(), app.getCandidateId()).orElse(null);
        return Optional.of(new ScreeningContext(app.getId(), app.getTenantId(), app.getCvId(), maybeJob.get(), cv));
    }

    /** Checks whether the candidate withdrew while screening was in progress. */
    @Transactional(readOnly = true)
    public boolean isWithdrawn(UUID applicationId) {
        return applicationRepository.findById(applicationId)
                .map(app -> app.getStatus() == ApplicationStatus.WITHDRAWN)
                .orElse(true);
    }
}

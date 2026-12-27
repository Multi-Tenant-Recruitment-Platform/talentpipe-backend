package com.talentpipe.matching;

import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.job.service.VacancyMatchGate;
import com.talentpipe.job.service.VacancyMatchGate.MatchableVacancy;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.matching.dto.CvJobMatchListResponse;
import com.talentpipe.matching.dto.CvJobMatchResponse;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Facade coordinating vacancy ownership checks, {@code PUBLISHED} state enforcement,
 * and tenant-scoped {@code pgvector} similarity queries.
 */
@Service
public class CvJobMatchingFacade implements RecruiterJobMatchingUseCase, InternalApplicationMatchingPort {

    public static final int MAX_LIMIT = 100;
    private static final String MATCH_NOT_FOUND = "CV match not found";

    private final VacancyMatchGate vacancyMatchGate;
    private final SimilarityQueryPort similarityQueryPort;

    public CvJobMatchingFacade(VacancyMatchGate vacancyMatchGate,
                               SimilarityQueryPort similarityQueryPort) {
        this.vacancyMatchGate = vacancyMatchGate;
        this.similarityQueryPort = similarityQueryPort;
    }

    @Override
    @Transactional(readOnly = true)
    public CvJobMatchListResponse rankCvs(VacancyViewer viewer, UUID jobId, int limit) {
        int boundedLimit = validateAndCapLimit(limit);
        MatchableVacancy vacancy = vacancyMatchGate.requirePublished(viewer, jobId);
        List<CvJobMatchResponse> matches =
                similarityQueryPort.rankEligible(vacancy.tenantId(), vacancy.vacancyId(), boundedLimit);
        return new CvJobMatchListResponse(vacancy.vacancyId(), matches);
    }

    @Override
    @Transactional(readOnly = true)
    public CvJobMatchResponse compareCv(VacancyViewer viewer, UUID jobId, UUID cvId) {
        MatchableVacancy vacancy = vacancyMatchGate.requirePublished(viewer, jobId);
        return similarityQueryPort.compareEligible(vacancy.tenantId(), vacancy.vacancyId(), cvId)
                .orElseThrow(() -> new ResourceNotFoundException(MATCH_NOT_FOUND));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<MatchScore> compareForTenant(UUID tenantId, UUID jobId, UUID cvId) {
        return similarityQueryPort.compareEligible(tenantId, jobId, cvId)
                .map(response -> MatchScore.of(response.score()));
    }

    private static int validateAndCapLimit(int limit) {
        if (limit < 1) {
            throw new InvalidRequestException("limit must be at least 1.");
        }
        return Math.min(limit, MAX_LIMIT);
    }
}

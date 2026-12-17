package com.talentpipe.application.screening;

import com.talentpipe.ai.dto.AiScreeningResponse;
import com.talentpipe.application.entity.ApplicationScore;
import com.talentpipe.application.entity.CriterionScore;
import com.talentpipe.application.entity.ScreeningResult;
import com.talentpipe.application.repository.ApplicationScoreRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persists AI screening outcomes in dedicated short write transactions.
 */
@Component
public class ApplicationScoreRecorder {

    private final ApplicationScoreRepository scoreRepository;

    public ApplicationScoreRecorder(ApplicationScoreRepository scoreRepository) {
        this.scoreRepository = scoreRepository;
    }

    /** Records a completed AI evaluation result. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSuccess(UUID applicationId, UUID tenantId, AiScreeningResponse response) {
        ScreeningResult result = toResult(response);
        Instant now = Instant.now();
        scoreRepository.findByApplicationId(applicationId)
                .ifPresentOrElse(
                        existing -> existing.recordSuccess(result, now),
                        () -> scoreRepository.save(ApplicationScore.createScored(applicationId, tenantId, result, now)));
    }

    /** Records a screening failure without quoting sensitive CV content. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(UUID applicationId, UUID tenantId, String failureReason) {
        scoreRepository.findByApplicationId(applicationId)
                .ifPresentOrElse(
                        existing -> existing.recordFailure(failureReason),
                        () -> scoreRepository.save(ApplicationScore.createFailed(applicationId, tenantId, failureReason)));
    }

    private static ScreeningResult toResult(AiScreeningResponse response) {
        List<CriterionScore> criteria = response.criterionScores() == null
                ? List.of()
                : response.criterionScores().stream()
                        .map(item -> new CriterionScore(item.name(), item.score(), item.rationale()))
                        .toList();
        return new ScreeningResult(
                response.overallScore(),
                response.summary(),
                response.strengths(),
                response.gaps(),
                criteria,
                response.modelVersion(),
                response.promptVersion(),
                response.cached());
    }
}

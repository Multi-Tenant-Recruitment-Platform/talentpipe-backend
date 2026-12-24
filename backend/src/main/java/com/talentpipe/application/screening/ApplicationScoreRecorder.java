package com.talentpipe.application.screening;

import com.talentpipe.ai.dto.AiScreeningResponse;
import com.talentpipe.application.entity.CriterionScore;
import com.talentpipe.application.entity.ScreeningResult;
import com.talentpipe.application.service.ApplicationScreeningService;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Hands a rescore's outcome to {@link ApplicationScreeningService}, so it is
 * judged and recorded exactly like a first screening.
 */
@Component
public class ApplicationScoreRecorder {

    private final ApplicationScreeningService screening;

    public ApplicationScoreRecorder(ApplicationScreeningService screening) {
        this.screening = screening;
    }

    /** Records a completed AI evaluation result. */
    public void recordSuccess(UUID applicationId, AiScreeningResponse response) {
        screening.recordResult(applicationId, toResult(response));
    }

    /** Records a screening failure without quoting sensitive CV content. */
    public void recordFailure(UUID applicationId, String failureReason) {
        screening.recordFailure(applicationId, failureReason);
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

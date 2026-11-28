package com.talentpipe.job.dto;

import com.talentpipe.ai.dto.AiScreeningRequest.CriterionWeight;
import java.util.List;
import java.util.UUID;

/**
 * Immutable vacancy payload passed across the job module boundary to the async screening worker.
 *
 * @param jobId          the vacancy being screened against
 * @param jobDescription formatted prompt context bounded for the AI service
 * @param criteriaWeights weighted criteria (empty when ideal matching is disabled)
 * @param blindMode      whether gender/honorific redaction applies to LLM prompts
 */
public record ScreeningJobContext(
        UUID jobId,
        String jobDescription,
        List<CriterionWeight> criteriaWeights,
        boolean blindMode
) {
}

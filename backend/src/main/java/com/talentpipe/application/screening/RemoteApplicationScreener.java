package com.talentpipe.application.screening;

import com.talentpipe.ai.AiScreeningClient;
import com.talentpipe.ai.dto.AiScreeningRequest;
import com.talentpipe.ai.dto.AiScreeningResponse;
import com.talentpipe.application.entity.CriterionScore;
import com.talentpipe.application.entity.ScreeningResult;
import com.talentpipe.application.screening.CvTextResolver.CvResolutionResult;
import com.talentpipe.application.screening.ScreeningContextLoader.ScreeningContext;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

/**
 * Screens through the AI service ({@code talentpipe.ai.screening-mode=remote}, the default).
 *
 * <p>The request is built the same way as a recruiter's rescore: the formatted
 * job description and normalized weights from {@link ScreeningContextLoader},
 * and CV text from {@link CvTextResolver}, which extracts it on the spot when
 * the upload-time extraction has not finished yet.</p>
 */
@Component
@ConditionalOnProperty(name = "talentpipe.ai.screening-mode", havingValue = "remote", matchIfMissing = true)
public class RemoteApplicationScreener implements ApplicationScreener {

    private final ScreeningContextLoader contexts;
    private final CvTextResolver cvTexts;
    private final AiScreeningClient client;

    public RemoteApplicationScreener(ScreeningContextLoader contexts, CvTextResolver cvTexts,
                                     AiScreeningClient client) {
        this.contexts = contexts;
        this.cvTexts = cvTexts;
        this.client = client;
    }

    @Override
    public ScreeningResult screen(ScreeningInput input) {
        ScreeningContext context = contexts.load(input.applicationId())
                .orElseThrow(() -> new ScreeningUnavailableException(
                        "The application or its vacancy is no longer available for screening."));
        CvResolutionResult resolution = cvTexts.resolveText(context);
        if (resolution instanceof CvResolutionResult.Unavailable unavailable) {
            throw new ScreeningUnavailableException(unavailable.reason());
        }
        String cvText = ((CvResolutionResult.Ready) resolution).text();
        AiScreeningRequest request = new AiScreeningRequest(cvText, context.job().jobDescription(),
                context.job().criteriaWeights(), context.job().blindMode(), false);
        AiScreeningResponse response;
        try {
            response = client.screen(request);
        } catch (RestClientException ex) {
            // The type only: an HTTP client's message can quote the response body.
            throw new ScreeningUnavailableException("The AI screening service could not be reached.", ex);
        }
        if (response == null) {
            throw new ScreeningUnavailableException("The AI screening service returned no result.");
        }
        List<CriterionScore> criteria = response.criterionScores() == null ? List.of()
                : response.criterionScores().stream()
                        .map(score -> new CriterionScore(score.name(), score.score(), score.rationale()))
                        .toList();
        return new ScreeningResult(response.overallScore(), response.summary(), response.strengths(),
                response.gaps(), criteria, response.modelVersion(), response.promptVersion(), response.cached());
    }
}

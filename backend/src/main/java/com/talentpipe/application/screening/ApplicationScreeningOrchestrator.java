package com.talentpipe.application.screening;

import com.talentpipe.ai.AiScreeningClient;
import com.talentpipe.ai.dto.AiScreeningRequest;
import com.talentpipe.ai.dto.AiScreeningResponse;
import com.talentpipe.application.screening.CvTextResolver.CvResolutionResult;
import com.talentpipe.application.screening.ScreeningContextLoader.ScreeningContext;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;

/**
 * Coordinates background CV text resolution, AI screening HTTP calls, and
 * outcome recording without holding any open database transaction across I/O.
 */
@Service
public class ApplicationScreeningOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(ApplicationScreeningOrchestrator.class);

    private final ScreeningContextLoader contextLoader;
    private final CvTextResolver cvTextResolver;
    private final AiScreeningClient aiScreeningClient;
    private final ApplicationScoreRecorder scoreRecorder;

    public ApplicationScreeningOrchestrator(ScreeningContextLoader contextLoader,
                                          CvTextResolver cvTextResolver,
                                          AiScreeningClient aiScreeningClient,
                                          ApplicationScoreRecorder scoreRecorder) {
        this.contextLoader = contextLoader;
        this.cvTextResolver = cvTextResolver;
        this.aiScreeningClient = aiScreeningClient;
        this.scoreRecorder = scoreRecorder;
    }

    /** Runs end-to-end AI evaluation for a single application off the web thread. */
    public void screen(UUID applicationId, boolean bypassCache) {
        ScreeningContext context = contextLoader.load(applicationId).orElse(null);
        if (context == null) {
            return;
        }
        CvResolutionResult resolution = cvTextResolver.resolveText(context);
        if (resolution instanceof CvResolutionResult.Unavailable unavailable) {
            scoreRecorder.recordFailure(applicationId, context.tenantId(), unavailable.reason());
            return;
        }
        String cvText = ((CvResolutionResult.Ready) resolution).text();
        evaluateWithAi(context, cvText, bypassCache);
    }

    private void evaluateWithAi(ScreeningContext context, String cvText, boolean bypassCache) {
        UUID applicationId = context.applicationId();
        UUID tenantId = context.tenantId();
        try {
            AiScreeningRequest request = new AiScreeningRequest(
                    cvText,
                    context.job().jobDescription(),
                    context.job().criteriaWeights(),
                    context.job().blindMode(),
                    bypassCache);
            AiScreeningResponse response = aiScreeningClient.screen(request);
            if (response == null) {
                scoreRecorder.recordFailure(applicationId, tenantId, "AI screening service returned an empty response.");
                return;
            }
            if (!contextLoader.isWithdrawn(applicationId)) {
                scoreRecorder.recordSuccess(applicationId, tenantId, response);
            }
        } catch (HttpStatusCodeException ex) {
            int status = ex.getStatusCode().value();
            log.warn("AI screening failed with HTTP {} for application {}", status, applicationId);
            scoreRecorder.recordFailure(applicationId, tenantId, "AI screening service returned HTTP " + status + ".");
        } catch (RestClientException ex) {
            log.warn("AI screening service unreachable for application {}: {}",
                    applicationId, ex.getClass().getSimpleName());
            scoreRecorder.recordFailure(applicationId, tenantId, "AI screening service unavailable.");
        } catch (RuntimeException ex) {
            String correlationId = UUID.randomUUID().toString();
            log.error("Unexpected screening error [correlationId={}, applicationId={}]",
                    correlationId, applicationId, ex);
            scoreRecorder.recordFailure(applicationId, tenantId,
                    "Unexpected screening error (ref: " + correlationId + ").");
        }
    }
}

package com.talentpipe.ai;

import com.talentpipe.ai.dto.EmbeddingRequestPayload;
import com.talentpipe.ai.dto.EmbeddingResponsePayload;
import java.util.Objects;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

/**
 * REST adapter calling the Python FastAPI {@code POST /api/v1/embed} endpoint.
 */
@Component
@ConditionalOnProperty(name = "talentpipe.ai.embedding.mode", havingValue = "remote", matchIfMissing = true)
public class RestEmbeddingClient implements EmbeddingClient {

    private static final String EMBED_ENDPOINT = "/api/v1/embed";

    private final RestTemplate restTemplate;
    private final EmbeddingProperties embeddingProperties;

    public RestEmbeddingClient(AiServiceProperties serviceProperties,
                               EmbeddingProperties embeddingProperties,
                               RestTemplateBuilder builder) {
        this.restTemplate = AiRestTemplates.build(serviceProperties, builder);
        this.embeddingProperties = embeddingProperties;
    }

    @Override
    public EmbeddingResult embed(String text, EmbeddingKind kind) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(kind, "kind");
        EmbeddingRequestPayload payload = new EmbeddingRequestPayload(text, kind.wireValue());
        EmbeddingResponsePayload response = postEmbedding(payload);
        return toEmbeddingResult(response);
    }

    @Override
    public String configuredModelVersion() {
        return embeddingProperties.model();
    }

    private EmbeddingResponsePayload postEmbedding(EmbeddingRequestPayload payload) {
        try {
            EmbeddingResponsePayload response =
                    restTemplate.postForObject(EMBED_ENDPOINT, payload, EmbeddingResponsePayload.class);
            if (response == null) {
                throw new EmbeddingUnavailableException("AI embedding service returned an empty response");
            }
            return response;
        } catch (RestClientException ex) {
            throw new EmbeddingUnavailableException(
                    "AI embedding service unreachable (" + ex.getClass().getSimpleName() + ")", ex);
        }
    }

    private EmbeddingResult toEmbeddingResult(EmbeddingResponsePayload response) {
        try {
            validateReportedDimensions(response.dimensions());
            EmbeddingVector vector = EmbeddingVector.of(response.embedding(), embeddingProperties.dimensions());
            return new EmbeddingResult(vector, response.modelVersion());
        } catch (IllegalArgumentException | NullPointerException ex) {
            throw new EmbeddingUnavailableException("AI embedding service returned an invalid vector", ex);
        }
    }

    private void validateReportedDimensions(int reportedDimensions) {
        if (reportedDimensions != embeddingProperties.dimensions()) {
            throw new IllegalArgumentException(
                    "Response dimensions " + reportedDimensions
                            + " did not match expected " + embeddingProperties.dimensions());
        }
    }
}

package com.talentpipe.ai;

import com.talentpipe.ai.AiMultipartRequests.CvUploadPayload;
import com.talentpipe.ai.dto.CvDetailsExtractionResponse;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

/**
 * Multipart REST adapter delegating structured CV detail parsing to the Python AI service.
 */
@Component
public class RestCvDetailsExtractor implements CvDetailsExtractor {

    private final RestTemplate restTemplate;

    public RestCvDetailsExtractor(AiServiceProperties properties, RestTemplateBuilder builder) {
        this.restTemplate = AiRestTemplates.build(properties, builder);
    }

    @Override
    public ExtractedCvDetailsResult extractDetails(byte[] fileBytes, String filename, String mimeType) {
        CvDetailsExtractionResponse response = AiMultipartRequests.postCv(
                restTemplate,
                "/api/v1/extract-details",
                new CvUploadPayload(fileBytes, filename, mimeType),
                CvDetailsExtractionResponse.class);
        if (response == null) {
            return null;
        }
        return new ExtractedCvDetailsResult(
                response.emptyOrScanned(),
                response.detailsExtracted(),
                response.modelVersion(),
                response.toStructuredFields());
    }
}

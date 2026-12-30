package com.talentpipe.ai;

import com.talentpipe.ai.AiMultipartRequests.CvUploadPayload;
import com.talentpipe.ai.dto.CvExtractionResponse;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

/**
 * Multipart REST adapter delegating PDF/DOCX CV extraction to the Python AI service.
 */
@Component
public class RestCvTextExtractor implements CvTextExtractor {

    private final RestTemplate restTemplate;

    public RestCvTextExtractor(AiServiceProperties properties, RestTemplateBuilder builder) {
        this.restTemplate = AiRestTemplates.build(properties, builder);
    }

    @Override
    public ExtractedCvResult extract(byte[] fileBytes, String filename, String mimeType) {
        CvExtractionResponse response = AiMultipartRequests.postCv(
                restTemplate,
                "/api/v1/extract",
                new CvUploadPayload(fileBytes, filename, mimeType),
                CvExtractionResponse.class);
        if (response == null) {
            return null;
        }
        return new ExtractedCvResult(
                response.extractedText(),
                response.charCount(),
                response.pageCount(),
                response.emptyOrScanned(),
                response.extractorVersion(),
                response.qualityWarnings());
    }
}

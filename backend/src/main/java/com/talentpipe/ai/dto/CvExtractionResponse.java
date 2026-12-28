package com.talentpipe.ai.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.util.List;

/**
 * Plain-text CV extraction wire response returned by Python {@code POST /api/v1/extract}.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record CvExtractionResponse(
        String extractedText,
        int charCount,
        int pageCount,
        String format,
        String extractor,
        boolean emptyOrScanned,
        String extractorVersion,
        List<String> qualityWarnings
) {

    public CvExtractionResponse {
        qualityWarnings = qualityWarnings == null ? List.of() : List.copyOf(qualityWarnings);
    }

    /** Backward-compatible 6-argument constructor for legacy callers and tests. */
    public CvExtractionResponse(
            String extractedText,
            int charCount,
            int pageCount,
            String format,
            String extractor,
            boolean emptyOrScanned) {
        this(extractedText, charCount, pageCount, format, extractor, emptyOrScanned, null, List.of());
    }

    /** Leaves {@code extractedText} out so candidate PII never enters logs. */
    @Override
    public String toString() {
        return "CvExtractionResponse[charCount=" + charCount
                + ", pageCount=" + pageCount
                + ", format=" + format
                + ", extractor=" + extractor
                + ", emptyOrScanned=" + emptyOrScanned
                + ", extractorVersion=" + extractorVersion
                + ", warnings=" + qualityWarnings.size() + "]";
    }
}

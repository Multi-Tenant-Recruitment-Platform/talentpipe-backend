package com.talentpipe.ai;

/**
 * Structured CV extraction result returned by {@link CvDetailsExtractor}.
 */
public record ExtractedCvDetailsResult(
        boolean emptyOrScanned,
        boolean detailsExtracted,
        String modelVersion,
        StructuredCvFields fields
) {

    @Override
    public String toString() {
        return "ExtractedCvDetailsResult[emptyOrScanned=" + emptyOrScanned
                + ", detailsExtracted=" + detailsExtracted
                + ", modelVersion=" + modelVersion + "]";
    }
}

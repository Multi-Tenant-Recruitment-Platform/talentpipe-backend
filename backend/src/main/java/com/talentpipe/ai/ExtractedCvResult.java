package com.talentpipe.ai;

import java.util.List;

/**
 * What {@link CvTextExtractor} found in a CV.
 *
 * @param text             the CV as plain text; empty when there is none
 * @param charCount        how many readable characters were found
 * @param pageCount        how many pages the file has
 * @param emptyOrScanned   whether there is too little text to work with — a scan, or
 *                         a design exported as outlines
 * @param extractorVersion version identifier of the extraction pipeline that produced this result
 * @param qualityWarnings  non-PII diagnostic warning codes (e.g. {@code HYBRID_IMAGE_HEAVY})
 */
public record ExtractedCvResult(
        String text,
        int charCount,
        int pageCount,
        boolean emptyOrScanned,
        String extractorVersion,
        List<String> qualityWarnings) {

    public ExtractedCvResult {
        qualityWarnings = qualityWarnings == null ? List.of() : List.copyOf(qualityWarnings);
    }

    /** Backward-compatible 4-argument constructor preserving existing call sites. */
    public ExtractedCvResult(String text, int charCount, int pageCount, boolean emptyOrScanned) {
        this(text, charCount, pageCount, emptyOrScanned, null, List.of());
    }

    /** Leaves the text out: it is a person's CV, and this ends up in logs. */
    @Override
    public String toString() {
        return "ExtractedCvResult[charCount=" + charCount + ", pageCount=" + pageCount
                + ", emptyOrScanned=" + emptyOrScanned
                + (extractorVersion != null ? ", extractorVersion=" + extractorVersion : "")
                + (!qualityWarnings.isEmpty() ? ", warnings=" + qualityWarnings : "")
                + "]";
    }
}

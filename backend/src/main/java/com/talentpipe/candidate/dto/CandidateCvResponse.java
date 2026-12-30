package com.talentpipe.candidate.dto;

import com.talentpipe.candidate.entity.CvExtractionStatus;

/**
 * Metadata and extracted details for a candidate's stored CV / resume.
 *
 * @param fileName         original name of the uploaded file
 * @param sizeBytes        size of the file in bytes
 * @param url              access/download URL for the CV
 * @param extractionStatus current text extraction status
 * @param warning          warning when fallback extraction found no readable text, or null
 * @param details          extracted or candidate-corrected CV fields, or null when unavailable
 */
public record CandidateCvResponse(
        String fileName,
        Long sizeBytes,
        String url,
        CvExtractionStatus extractionStatus,
        CvWarningResponse warning,
        CandidateCvDetailsResponse details
) {

    /** Backward-compatible 3-arg constructor for tests and legacy callers. */
    public CandidateCvResponse(String fileName, Long sizeBytes, String url) {
        this(fileName, sizeBytes, url, null, null, null);
    }
}

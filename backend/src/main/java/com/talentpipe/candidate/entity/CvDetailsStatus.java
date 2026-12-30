package com.talentpipe.candidate.entity;

/** Extraction state of structured fields in {@link CandidateCvDetails}. */
public enum CvDetailsStatus {
    PENDING,
    EXTRACTED,
    EMPTY_OR_SCANNED,
    FAILED
}

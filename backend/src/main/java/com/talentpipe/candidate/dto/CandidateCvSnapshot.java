package com.talentpipe.candidate.dto;

import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.extraction.CvExtractionRecorder.CvFile;

/**
 * Immutable candidate CV state needed by the screening orchestrator.
 *
 * @param status        current extraction lifecycle state
 * @param extractedText plain text content when {@code EXTRACTED}
 * @param file          storage pointer for backfilling {@code PENDING} extractions
 */
public record CandidateCvSnapshot(
        CvExtractionStatus status,
        String extractedText,
        CvFile file
) {
}

package com.talentpipe.candidate.event;

import com.talentpipe.candidate.entity.CvExtractionStatus;
import java.util.UUID;

/**
 * Published when CV text extraction settles on {@code EMPTY_OR_SCANNED} or {@code FAILED}.
 * Carries only ids and status — never CV text or personal data.
 */
public record CvExtractionCompletedEvent(UUID cvId, CvExtractionStatus status) {
}

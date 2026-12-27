package com.talentpipe.candidate.event;

import java.util.UUID;

/**
 * Domain event published when a CV reaches {@code EXTRACTED} status with plain text ready
 * for embedding. Carries only the CV id — never personal text.
 */
public record CvTextExtractedEvent(UUID cvId) {
}

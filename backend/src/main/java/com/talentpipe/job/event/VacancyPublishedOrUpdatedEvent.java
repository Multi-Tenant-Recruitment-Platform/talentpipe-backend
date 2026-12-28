package com.talentpipe.job.event;

import java.util.UUID;

/**
 * Domain event published when a job vacancy is published or edited while {@code PUBLISHED}.
 * Carries identifiers only — never advert text.
 */
public record VacancyPublishedOrUpdatedEvent(UUID vacancyId, UUID tenantId) {
}

package com.talentpipe.application.event;

import com.talentpipe.application.entity.ApplicationStatus;
import java.util.UUID;

/**
 * The status the candidate sees really changed, whichever feature changed it.
 *
 * <p>Raised by {@code Application} itself and published when the application is
 * saved, inside that transaction. {@link ApplicationStatusChangedEvent} is a
 * different thing: only {@code ApplicationService} publishes it, for the
 * history line it writes.</p>
 */
public record CandidateStatusChangedEvent(UUID applicationId, UUID tenantId, UUID jobId, UUID candidateId,
                                          ApplicationStatus status) {
}

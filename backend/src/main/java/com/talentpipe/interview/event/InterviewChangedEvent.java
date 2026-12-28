package com.talentpipe.interview.event;

import com.talentpipe.interview.entity.InterviewAction;
import java.util.List;
import java.util.UUID;

/**
 * An interview was booked, moved or cancelled. Published inside the
 * transaction that did it.
 *
 * @param panelBefore the interviewers before the change; empty when it was just booked
 * @param panel       the interviewers now; on a cancellation, those it was cancelled for
 * @param actorUserId who made the change
 */
public record InterviewChangedEvent(UUID tenantId, UUID interviewId, UUID applicationId, UUID candidateId,
                                    InterviewAction action, List<UUID> panelBefore, List<UUID> panel,
                                    UUID actorUserId) {
}

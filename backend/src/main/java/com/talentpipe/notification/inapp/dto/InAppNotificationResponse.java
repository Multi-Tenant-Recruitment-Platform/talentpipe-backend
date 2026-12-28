package com.talentpipe.notification.inapp.dto;

import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.notification.inapp.entity.InAppNotificationType;
import java.time.Instant;
import java.util.UUID;

/**
 * One line of the bell or the notifications page. It carries what the client
 * needs to write the sentence and link to the item, not the sentence itself.
 *
 * @param companyName       for a candidate; null for company members, who know theirs
 * @param applicantName     for company members, "Applicant #n" while blind hiring hides the name; null for a
 *                          candidate, and when the reader no longer has the interview
 * @param applicationStatus the status a candidate was told about, on {@code APPLICATION_STATUS_CHANGED} only
 * @param interview         the interview as it stands now; null when the notification is not about one
 */
public record InAppNotificationResponse(UUID id, InAppNotificationType type, Instant createdAt, boolean read,
                                        UUID applicationId, UUID jobId, String jobTitle, String companyName,
                                        String applicantName, ApplicationStatus applicationStatus,
                                        Interview interview) {

    public record Interview(UUID id, String roundName, Instant startAt, String timeZone) {
    }
}

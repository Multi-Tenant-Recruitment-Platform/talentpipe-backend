package com.talentpipe.notification.inapp.service;

import java.util.UUID;

/**
 * Whose notifications are being read: a company member or a candidate. Built
 * by the controller from the access token, never from the request.
 *
 * @param tenantId          the member's company; null for a candidate
 * @param userId            null for a candidate
 * @param seesAllApplicants the member holds {@code applications.view.all}
 * @param candidateId       null for a company member
 */
public record NotificationReader(UUID tenantId, UUID userId, boolean seesAllApplicants, UUID candidateId) {

    public static NotificationReader member(UUID tenantId, UUID userId, boolean seesAllApplicants) {
        return new NotificationReader(tenantId, userId, seesAllApplicants, null);
    }

    public static NotificationReader candidate(UUID candidateId) {
        return new NotificationReader(null, null, false, candidateId);
    }

    public boolean isCandidate() {
        return candidateId != null;
    }
}

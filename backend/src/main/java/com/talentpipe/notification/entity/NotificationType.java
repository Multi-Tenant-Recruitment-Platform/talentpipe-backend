package com.talentpipe.notification.entity;

/**
 * Kind of outbound notification. The kinds sent to company users mirror the
 * CHECK constraint on notifications.type; APPLICATION_REJECTED goes only to
 * candidates, whose mail is never stored there.
 */
public enum NotificationType {
    EMAIL_VERIFICATION,
    PASSWORD_RESET,
    INVITATION,
    APPLICATION_WITHDRAWN,
    APPLICATION_REJECTED
}

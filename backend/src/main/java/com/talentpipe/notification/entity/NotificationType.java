package com.talentpipe.notification.entity;

/** Kind of outbound notification. Mirrors the CHECK constraint on notifications.type. */
public enum NotificationType {
    EMAIL_VERIFICATION,
    PASSWORD_RESET,
    INVITATION,
    APPLICATION_WITHDRAWN,
    /** Sent to a rejected candidate; candidate mail is never written to the tenant-scoped table. */
    APPLICATION_REJECTED
}

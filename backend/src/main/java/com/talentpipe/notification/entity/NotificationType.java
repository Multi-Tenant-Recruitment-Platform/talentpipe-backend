package com.talentpipe.notification.entity;

/** Kind of outbound notification — mirrors the CHECK constraint on notifications.type. */
public enum NotificationType {
    EMAIL_VERIFICATION,
    PASSWORD_RESET,
    INVITATION,
    APPLICATION_WITHDRAWN,
    /** Sent to a candidate rejected by AI screening; never written to the tenant-scoped table. */
    APPLICATION_REJECTED,
    ACCOUNT_LOCKED,
    EMAIL_CHANGE
}

/**
 * Notification module: emails, and the in-app notifications behind the bell.
 *
 * <p>Emails: a module publishes {@code NotificationRequestedEvent} and the
 * dispatcher sends it after commit. In-app notifications live in
 * {@code notification.inapp}, which listens to what the other modules announce
 * (ADR-19).</p>
 */
package com.talentpipe.notification;

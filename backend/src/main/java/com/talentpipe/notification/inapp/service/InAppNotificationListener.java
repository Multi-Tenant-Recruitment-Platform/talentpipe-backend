package com.talentpipe.notification.inapp.service;

import com.talentpipe.application.event.ApplicationSubmittedEvent;
import com.talentpipe.application.event.CandidateStatusChangedEvent;
import com.talentpipe.interview.event.InterviewChangedEvent;
import com.talentpipe.interview.event.InterviewFeedbackSubmittedEvent;
import com.talentpipe.notification.inapp.entity.InAppNotification;
import com.talentpipe.notification.inapp.entity.InAppNotificationType;
import com.talentpipe.notification.inapp.repository.InAppNotificationRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Turns what the other modules announce into in-app notifications.
 *
 * <p>Listens synchronously, like {@code ApplicationHistoryRecorder}, so the
 * notifications are saved in the transaction that made the change: both commit
 * or neither does. Nobody is told about what they did themselves.</p>
 */
@Component
public class InAppNotificationListener {

    private final InAppNotificationRepository notifications;
    private final NotificationRecipients recipients;
    private final Clock clock;

    InAppNotificationListener(InAppNotificationRepository notifications, NotificationRecipients recipients,
                              Clock clock) {
        this.notifications = notifications;
        this.recipients = recipients;
        this.clock = clock;
    }

    @EventListener
    public void onSubmitted(ApplicationSubmittedEvent submitted) {
        Instant now = clock.instant();
        notifications.saveAll(forMembers(submitted.tenantId(),
                recipients.vacancyTeam(submitted.tenantId(), submitted.jobId()),
                InAppNotificationType.NEW_APPLICATION, submitted.applicationId(), null, now));
    }

    /** A withdrawal is news to the company; any other change to the candidate. */
    @EventListener
    public void onStatusChanged(CandidateStatusChangedEvent changed) {
        Instant now = clock.instant();
        switch (changed.status()) {
            case WITHDRAWN -> {
                Set<UUID> told = new HashSet<>(recipients.vacancyTeam(changed.tenantId(), changed.jobId()));
                told.addAll(recipients.upcomingInterviewers(changed.tenantId(), changed.applicationId(), now));
                notifications.saveAll(forMembers(changed.tenantId(), told,
                        InAppNotificationType.APPLICATION_WITHDRAWN, changed.applicationId(), null, now));
            }
            case IN_REVIEW, SHORTLISTED, REJECTED -> notifications.save(InAppNotification.statusChanged(
                    changed.tenantId(), changed.candidateId(), changed.applicationId(), changed.status(), now));
            case APPLIED -> {
                // Where every application starts; nothing to tell.
            }
        }
    }

    @EventListener
    public void onInterviewChanged(InterviewChangedEvent changed) {
        Instant now = clock.instant();
        List<InAppNotification> created = new ArrayList<>();
        InAppNotificationType type = switch (changed.action()) {
            case SCHEDULED -> InAppNotificationType.INTERVIEW_SCHEDULED;
            case RESCHEDULED -> InAppNotificationType.INTERVIEW_RESCHEDULED;
            case CANCELLED -> InAppNotificationType.INTERVIEW_CANCELLED;
        };
        // To someone who joined or left the panel, a rescheduled interview is a new one, or gone.
        for (UUID userId : interviewers(changed, changed.panel())) {
            boolean joined = !changed.panelBefore().contains(userId);
            created.add(aboutInterview(changed, userId,
                    joined ? InAppNotificationType.INTERVIEW_SCHEDULED : type, now));
        }
        for (UUID userId : interviewers(changed, changed.panelBefore())) {
            if (!changed.panel().contains(userId)) {
                created.add(aboutInterview(changed, userId, InAppNotificationType.INTERVIEW_PANEL_REMOVED, now));
            }
        }
        created.add(InAppNotification.forCandidate(changed.tenantId(), changed.candidateId(), type,
                changed.applicationId(), changed.interviewId(), now));

        notifications.deleteFeedbackOwed(changed.tenantId(), changed.interviewId());
        notifications.saveAll(created);
    }

    @EventListener
    public void onFeedbackSubmitted(InterviewFeedbackSubmittedEvent submitted) {
        notifications.markFeedbackOwedRead(submitted.tenantId(), submitted.interviewId(),
                submitted.interviewerUserId(), clock.instant());
    }

    // ----------------------------------------------------------------- parts

    /** The active ones among {@code panel}, without the person who made the change. */
    private Set<UUID> interviewers(InterviewChangedEvent changed, Collection<UUID> panel) {
        Set<UUID> told = new HashSet<>(recipients.active(changed.tenantId(), panel));
        told.remove(changed.actorUserId());
        return told;
    }

    private static InAppNotification aboutInterview(InterviewChangedEvent changed, UUID userId,
                                                    InAppNotificationType type, Instant now) {
        return InAppNotification.forMember(changed.tenantId(), userId, type, changed.applicationId(),
                changed.interviewId(), now);
    }

    private static List<InAppNotification> forMembers(UUID tenantId, Collection<UUID> userIds,
                                                      InAppNotificationType type, UUID applicationId,
                                                      UUID interviewId, Instant now) {
        return userIds.stream()
                .map(userId -> InAppNotification.forMember(tenantId, userId, type, applicationId, interviewId, now))
                .toList();
    }
}

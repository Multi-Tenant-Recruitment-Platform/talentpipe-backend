package com.talentpipe.notification.inapp.controller;

import com.talentpipe.common.dto.PageResponse;
import com.talentpipe.notification.inapp.dto.InAppNotificationResponse;
import com.talentpipe.notification.inapp.dto.UnreadCountResponse;
import com.talentpipe.notification.inapp.service.InAppNotificationService;
import com.talentpipe.notification.inapp.service.NotificationReader;
import com.talentpipe.security.Authorities;
import com.talentpipe.security.Permission;
import com.talentpipe.security.UserPrincipal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The caller's own notifications, for company members and candidates alike.
 * Whose they are comes from the access token; there is no way to ask for
 * anyone else's.
 */
@RestController
@RequestMapping("/api/v1/notifications")
@PreAuthorize("hasAuthority('" + Authorities.COMPANY_MEMBER + "') or hasRole('CANDIDATE')")
public class InAppNotificationController {

    private final InAppNotificationService notifications;

    public InAppNotificationController(InAppNotificationService notifications) {
        this.notifications = notifications;
    }

    @GetMapping
    public PageResponse<InAppNotificationResponse> list(Authentication authentication,
                                                        @RequestParam(defaultValue = "0") int page,
                                                        @RequestParam(defaultValue = "20") int size,
                                                        @RequestParam(defaultValue = "false") boolean unreadOnly) {
        return notifications.list(reader(authentication), page, size, unreadOnly);
    }

    @GetMapping("/unread-count")
    public UnreadCountResponse unreadCount(Authentication authentication) {
        return new UnreadCountResponse(notifications.unreadCount(reader(authentication)));
    }

    @PostMapping("/{notificationId}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markRead(Authentication authentication, @PathVariable UUID notificationId) {
        notifications.markRead(reader(authentication), notificationId);
    }

    @PostMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markAllRead(Authentication authentication) {
        notifications.markAllRead(reader(authentication));
    }

    private static NotificationReader reader(Authentication authentication) {
        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        boolean companyMember = authentication.getAuthorities().stream()
                .anyMatch(authority -> Authorities.COMPANY_MEMBER.equals(authority.getAuthority()));
        return companyMember
                ? NotificationReader.member(principal.tenantId(), principal.id(),
                        Authorities.has(authentication, Permission.APPLICATIONS_VIEW_ALL))
                : NotificationReader.candidate(principal.id());
    }
}

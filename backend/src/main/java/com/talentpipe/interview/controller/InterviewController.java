package com.talentpipe.interview.controller;

import com.talentpipe.application.service.ApplicantViewer;
import com.talentpipe.interview.dto.CandidateInterviewResponse;
import com.talentpipe.interview.dto.InterviewFeedbackRequest;
import com.talentpipe.interview.dto.InterviewResponse;
import com.talentpipe.interview.dto.InterviewerInterviewResponse;
import com.talentpipe.interview.dto.RescheduleInterviewRequest;
import com.talentpipe.interview.dto.ScheduleInterviewRequest;
import com.talentpipe.interview.service.InterviewService;
import com.talentpipe.security.Authorities;
import com.talentpipe.security.Permission;
import com.talentpipe.security.RequireCompanyMember;
import com.talentpipe.security.RequirePermission;
import com.talentpipe.security.UserPrincipal;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Interview scheduling and feedback (S9-FS1.1, S9-FS2.1).
 *
 * <p>Company endpoints use the same applicant visibility as the applicant
 * dashboard (vacancies the member works on, or all with
 * {@code applications.view.all}). Scheduling needs {@code interviews.schedule};
 * feedback is submitted by the interview's own panellists holding
 * {@code interviews.conduct}. Candidates list only their own interviews from
 * their own endpoint.</p>
 */
@RestController
public class InterviewController {

    private final InterviewService interviews;

    public InterviewController(InterviewService interviews) {
        this.interviews = interviews;
    }

    /** Books an interview for a candidate in an interview stage. */
    @RequirePermission(Permission.Keys.INTERVIEWS_SCHEDULE)
    @PostMapping("/api/v1/applications/{applicationId}/interviews")
    @ResponseStatus(HttpStatus.CREATED)
    public InterviewResponse schedule(Authentication authentication, @PathVariable UUID applicationId,
                                      @Valid @RequestBody ScheduleInterviewRequest request) {
        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        return interviews.schedule(viewer(authentication), principal.id(), applicationId, request);
    }

    /** Every interview booked for the application, in start order. */
    @RequireCompanyMember
    @GetMapping("/api/v1/applications/{applicationId}/interviews")
    public List<InterviewResponse> listForApplication(Authentication authentication,
                                                       @PathVariable UUID applicationId) {
        return interviews.listForApplication(viewer(authentication), applicationId);
    }

    /** One interview with its panel, change history and feedback. */
    @RequireCompanyMember
    @GetMapping("/api/v1/interviews/{interviewId}")
    public InterviewResponse detail(Authentication authentication, @PathVariable UUID interviewId) {
        return interviews.detail(viewer(authentication), interviewId);
    }

    /** Reschedules an interview, its place and/or its panel. */
    @RequirePermission(Permission.Keys.INTERVIEWS_SCHEDULE)
    @PatchMapping("/api/v1/interviews/{interviewId}")
    public InterviewResponse reschedule(Authentication authentication, @PathVariable UUID interviewId,
                                        @Valid @RequestBody RescheduleInterviewRequest request) {
        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        return interviews.reschedule(viewer(authentication), principal.id(), interviewId, request);
    }

    /** Cancels an interview; idempotent once cancelled. */
    @RequirePermission(Permission.Keys.INTERVIEWS_SCHEDULE)
    @PostMapping("/api/v1/interviews/{interviewId}/cancel")
    public InterviewResponse cancel(Authentication authentication, @PathVariable UUID interviewId) {
        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        return interviews.cancel(viewer(authentication), principal.id(), interviewId);
    }

    /** A panellist submits their scores, notes and recommendation once. */
    @RequirePermission(Permission.Keys.INTERVIEWS_CONDUCT)
    @PostMapping("/api/v1/interviews/{interviewId}/feedback")
    public InterviewResponse submitFeedback(Authentication authentication, @PathVariable UUID interviewId,
                                            @Valid @RequestBody InterviewFeedbackRequest request) {
        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        return interviews.submitFeedback(viewer(authentication), principal.id(), interviewId, request);
    }

    /** The signed-in company member's own interviews (as an interviewer). */
    @RequireCompanyMember
    @GetMapping("/api/v1/interviews/mine")
    public List<InterviewerInterviewResponse> mineForInterviewer(
            @AuthenticationPrincipal UserPrincipal principal) {
        return interviews.mineForInterviewer(principal.id(), principal.tenantId());
    }

    /** The signed-in candidate's own interviews, with no scores, notes or results. */
    @PreAuthorize("hasRole('CANDIDATE')")
    @GetMapping("/api/v1/candidates/me/interviews")
    public List<CandidateInterviewResponse> mineForCandidate(
            @AuthenticationPrincipal UserPrincipal principal) {
        return interviews.mineForCandidate(principal.id());
    }

    private static ApplicantViewer viewer(Authentication authentication) {
        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        return new ApplicantViewer(principal.tenantId(), principal.id(),
                Authorities.has(authentication, Permission.APPLICATIONS_VIEW_ALL));
    }
}

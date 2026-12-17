package com.talentpipe.application.controller;

import com.talentpipe.application.dto.ApplicationListQuery;
import com.talentpipe.application.dto.RescoreAcceptedResponse;
import com.talentpipe.application.dto.ScoredApplicationResponse;
import com.talentpipe.application.service.RecruiterScreeningService;
import com.talentpipe.common.dto.PageResponse;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.security.Authorities;
import com.talentpipe.security.Permission;
import com.talentpipe.security.RequireCompanyMember;
import com.talentpipe.security.RequirePermission;
import com.talentpipe.security.UserPrincipal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Recruiter-facing endpoints for sorted AI-screened applicant listings and
 * manual re-screening triggers.
 */
@RestController
@RequestMapping("/api/v1")
public class ApplicationScreeningController {

    private final RecruiterScreeningService recruiterScreeningService;

    public ApplicationScreeningController(RecruiterScreeningService recruiterScreeningService) {
        this.recruiterScreeningService = recruiterScreeningService;
    }

    /**
     * Lists a vacancy's applicants ordered by AI screening score or submission time.
     * Scoped by {@code applications.view.all} or vacancies the caller works on (404 otherwise).
     */
    @RequireCompanyMember
    @GetMapping("/jobs/{jobId}/applications")
    public PageResponse<ScoredApplicationResponse> listApplications(
            Authentication authentication,
            @PathVariable("jobId") UUID jobId,
            ApplicationListQuery query) {
        return recruiterScreeningService.listForVacancy(viewer(authentication), jobId, query);
    }

    /**
     * Triggers an asynchronous re-screening pass (bypassing AI cache) for one application.
     */
    @RequirePermission(Permission.Keys.APPLICATIONS_MANAGE)
    @PostMapping("/applications/{applicationId}/rescore")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public RescoreAcceptedResponse rescoreApplication(
            Authentication authentication,
            @PathVariable("applicationId") UUID applicationId) {
        return recruiterScreeningService.requestRescore(viewer(authentication), applicationId);
    }

    private static VacancyViewer viewer(Authentication authentication) {
        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        return new VacancyViewer(
                principal.tenantId(),
                principal.id(),
                Authorities.has(authentication, Permission.APPLICATIONS_VIEW_ALL));
    }
}

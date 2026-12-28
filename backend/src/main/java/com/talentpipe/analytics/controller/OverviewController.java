package com.talentpipe.analytics.controller;

import com.talentpipe.analytics.dto.Overview;
import com.talentpipe.analytics.service.OverviewService;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.security.Authorities;
import com.talentpipe.security.Permission;
import com.talentpipe.security.RequireCompanyMember;
import com.talentpipe.security.UserPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The figures on the Overview page.
 *
 * <p>Open to any company member; how far the figures reach is the service's
 * rule. The tenant always comes from the access token.</p>
 */
@RestController
@RequestMapping("/api/v1/overview")
public class OverviewController {

    private final OverviewService overview;

    public OverviewController(OverviewService overview) {
        this.overview = overview;
    }

    @RequireCompanyMember
    @GetMapping
    public Overview get(Authentication authentication) {
        return overview.get(
                viewer(authentication, Permission.JOBS_VIEW_ALL),
                viewer(authentication, Permission.APPLICATIONS_VIEW_ALL));
    }

    private static VacancyViewer viewer(Authentication authentication, Permission seesAll) {
        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        return new VacancyViewer(principal.tenantId(), principal.id(), Authorities.has(authentication, seesAll));
    }
}

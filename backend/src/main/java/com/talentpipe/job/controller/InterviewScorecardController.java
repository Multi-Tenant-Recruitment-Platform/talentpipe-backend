package com.talentpipe.job.controller;

import com.talentpipe.job.dto.ScorecardRequest;
import com.talentpipe.job.dto.ScorecardResponse;
import com.talentpipe.job.dto.ScorecardSummary;
import com.talentpipe.job.service.InterviewScorecardService;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.security.Authorities;
import com.talentpipe.security.Permission;
import com.talentpipe.security.RequireCompanyMember;
import com.talentpipe.security.UserPrincipal;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The scorecards of a vacancy's interview rounds (S8-FS1.1). The frontend's
 * half of this contract is {@code src/api/scorecards.ts}.
 *
 * <p>Any company member who may see the vacancy may read them, with the same
 * visibility as {@code GET /jobs/{id}}: interviewers will fill them in.
 * Saving one needs {@code jobs.manage} or {@code interviews.schedule}.
 * The tenant always comes from the access token; a vacancy outside the
 * caller's reach answers 404, never 403.</p>
 */
@RestController
@RequestMapping("/api/v1/jobs/{jobId}")
public class InterviewScorecardController {

    /** Who may change a scorecard: whoever manages vacancies or schedules their interviews. */
    static final String CAN_EDIT_SCORECARDS = "hasAuthority('" + Permission.Keys.JOBS_MANAGE
            + "') or hasAuthority('" + Permission.Keys.INTERVIEWS_SCHEDULE + "')";

    private final InterviewScorecardService scorecards;

    public InterviewScorecardController(InterviewScorecardService scorecards) {
        this.scorecards = scorecards;
    }

    /** Each interview round of the vacancy in pipeline order, and whether its scorecard is defined. */
    @RequireCompanyMember
    @GetMapping("/scorecards")
    public List<ScorecardSummary> list(Authentication authentication, @PathVariable UUID jobId) {
        return scorecards.list(viewer(authentication), jobId);
    }

    /** One interview round's scorecard; {@code criteria} is empty while none is defined. 422 for other stages. */
    @RequireCompanyMember
    @GetMapping("/stages/{stageId}/scorecard")
    public ScorecardResponse get(Authentication authentication, @PathVariable UUID jobId,
                                 @PathVariable UUID stageId) {
        return scorecards.get(viewer(authentication), jobId, stageId);
    }

    /**
     * Replaces one interview round's scorecard. 400 when there are no criteria
     * or more than 20, a name is blank, too long or repeated, or a score scale
     * other than 10 is sent; 422 when the stage is not an interview or the
     * vacancy is archived.
     */
    @PreAuthorize(CAN_EDIT_SCORECARDS)
    @PutMapping("/stages/{stageId}/scorecard")
    public ScorecardResponse replace(Authentication authentication, @PathVariable UUID jobId,
                                     @PathVariable UUID stageId, @Valid @RequestBody ScorecardRequest request) {
        return scorecards.replace(viewer(authentication), jobId, stageId, request);
    }

    private static VacancyViewer viewer(Authentication authentication) {
        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        return new VacancyViewer(principal.tenantId(), principal.id(),
                Authorities.has(authentication, Permission.JOBS_VIEW_ALL));
    }
}

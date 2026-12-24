package com.talentpipe.application.controller;

import com.talentpipe.application.dto.ApplicantReview;
import com.talentpipe.application.dto.PipelineBoard;
import com.talentpipe.application.dto.StageMoveRequest;
import com.talentpipe.application.service.ApplicantReviewService;
import com.talentpipe.application.service.ApplicantStageService;
import com.talentpipe.application.service.PipelineBoardService;
import com.talentpipe.security.Permission;
import com.talentpipe.security.RequireCompanyMember;
import com.talentpipe.security.RequirePermission;
import com.talentpipe.security.UserPrincipal;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The pipeline board: a vacancy's stages with its applicants, safe stage
 * moves, and one application's stage history (MRP-405).
 *
 * <p>Any company member may open the board of a vacancy they work on (or see
 * every vacancy's via {@code applications.view.all}); anyone else gets 404,
 * like a missing vacancy. Moving a candidate needs
 * {@code applications.manage} as well.</p>
 */
@RestController
public class PipelineBoardController {

    private final PipelineBoardService boards;
    private final ApplicantStageService stageMoves;
    private final ApplicantReviewService reviews;

    public PipelineBoardController(PipelineBoardService boards, ApplicantStageService stageMoves,
                                   ApplicantReviewService reviews) {
        this.boards = boards;
        this.stageMoves = stageMoves;
        this.reviews = reviews;
    }

    /**
     * The vacancy's stages in order, with every applicant placed on them,
     * their scores, versions and days-in-stage timestamps.
     *
     * @param includeInactive true also returns rejected and withdrawn cards
     */
    @RequireCompanyMember
    @GetMapping("/api/v1/jobs/{jobId}/board")
    public PipelineBoard board(Authentication authentication, @PathVariable UUID jobId,
                               @RequestParam(defaultValue = "false") boolean includeInactive) {
        return boards.board(ApplicantViewers.of(authentication), jobId, includeInactive);
    }

    /**
     * Moves one applicant to another stage of their vacancy's pipeline and
     * returns the application as it now stands. Interview targets without a
     * scorecard answer 422 {@code SCORECARD_REQUIRED}; a rejected/withdrawn
     * application answers 422; a stale version answers 409.
     */
    @RequirePermission(Permission.Keys.APPLICATIONS_MANAGE)
    @PatchMapping("/api/v1/applications/{applicationId}/stage")
    public ApplicantReview moveStage(Authentication authentication, @PathVariable UUID applicationId,
                                     @Valid @RequestBody StageMoveRequest request) {
        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        stageMoves.move(ApplicantViewers.of(authentication), principal.id(), applicationId, request);
        return reviews.review(ApplicantViewers.of(authentication), applicationId);
    }
}

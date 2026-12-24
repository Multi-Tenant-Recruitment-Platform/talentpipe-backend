package com.talentpipe.application.controller;

import com.talentpipe.application.dto.BulkMoveRequest;
import com.talentpipe.application.dto.BulkMoveResponse;
import com.talentpipe.application.service.ApplicantBulkMoveService;
import com.talentpipe.security.Permission;
import com.talentpipe.security.RequirePermission;
import com.talentpipe.security.UserPrincipal;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Moving several applicants of one vacancy at once. */
@RestController
public class ApplicantBulkMoveController {

    private final ApplicantBulkMoveService bulkMoves;

    public ApplicantBulkMoveController(ApplicantBulkMoveService bulkMoves) {
        this.bulkMoves = bulkMoves;
    }

    /** Moves up to 50 applicants to one stage of the vacancy's pipeline: all of them or none. */
    @RequirePermission(Permission.Keys.APPLICATIONS_MANAGE)
    @PostMapping("/api/v1/jobs/{jobId}/applicants/bulk-move")
    public BulkMoveResponse move(Authentication authentication, @PathVariable UUID jobId,
                                 @Valid @RequestBody BulkMoveRequest request) {
        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        return bulkMoves.move(ApplicantViewers.of(authentication), principal.id(), jobId, request);
    }
}

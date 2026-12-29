package com.talentpipe.candidate.controller;

import com.talentpipe.candidate.dto.RequestEmailChangeRequest;
import com.talentpipe.candidate.service.CandidateEmailChangeService;
import com.talentpipe.security.UserPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Authenticated candidate email-change request endpoint (SRP split from profile update). */
@RestController
@RequestMapping("/api/v1/candidates/me/email-change")
@PreAuthorize("hasRole('CANDIDATE')")
public class CandidateEmailChangeController {

    private final CandidateEmailChangeService emailChangeService;

    public CandidateEmailChangeController(CandidateEmailChangeService emailChangeService) {
        this.emailChangeService = emailChangeService;
    }

    @PostMapping
    public ResponseEntity<Void> requestEmailChange(
            @AuthenticationPrincipal UserPrincipal principal,
            @Valid @RequestBody RequestEmailChangeRequest request) {
        emailChangeService.requestChange(principal.id(), request.newEmail(), request.currentPassword());
        return ResponseEntity.accepted().build();
    }
}

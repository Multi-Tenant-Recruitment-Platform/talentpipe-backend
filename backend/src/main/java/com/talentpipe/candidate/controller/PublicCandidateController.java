package com.talentpipe.candidate.controller;

import com.talentpipe.candidate.dto.CandidateProfile;
import com.talentpipe.candidate.dto.CandidateRegisterRequest;
import com.talentpipe.candidate.dto.ConfirmEmailChangeRequest;
import com.talentpipe.candidate.service.CandidateEmailChangeService;
import com.talentpipe.candidate.service.CandidateService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public candidate endpoints (unauthenticated). */
@RestController
@RequestMapping("/api/v1/public/candidates")
public class PublicCandidateController {

    private final CandidateService candidateService;
    private final CandidateEmailChangeService emailChangeService;

    @Autowired
    public PublicCandidateController(CandidateService candidateService,
                                     CandidateEmailChangeService emailChangeService) {
        this.candidateService = candidateService;
        this.emailChangeService = emailChangeService;
    }

    public PublicCandidateController(CandidateService candidateService) {
        this(candidateService, null);
    }

    @PostMapping("/register")
    public ResponseEntity<CandidateProfile> register(@Valid @RequestBody CandidateRegisterRequest request) {
        CandidateProfile profile = candidateService.register(request);
        if (profile == null) {
            return ResponseEntity.accepted().build();
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(profile);
    }

    @PostMapping("/email-change/confirm")
    public ResponseEntity<Void> confirmEmailChange(@Valid @RequestBody ConfirmEmailChangeRequest request) {
        emailChangeService.confirmChange(request.token());
        return ResponseEntity.ok().build();
    }
}

package com.talentpipe.candidate.controller;

import com.talentpipe.candidate.dto.CandidateCvDetailsResponse;
import com.talentpipe.candidate.dto.MyCandidateProfileResponse;
import com.talentpipe.candidate.dto.UpdateCandidateCvDetailsRequest;
import com.talentpipe.candidate.dto.UpdateCandidateProfileRequest;
import com.talentpipe.candidate.service.CandidateCvDetailsService;
import com.talentpipe.candidate.service.CandidateCvService;
import com.talentpipe.candidate.service.CandidateProfileService;
import com.talentpipe.security.UserPrincipal;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Controller managing the authenticated candidate's own profile, photo, and CV.
 */
@RestController
@RequestMapping("/api/v1/candidates/me")
@PreAuthorize("hasRole('CANDIDATE')")
public class CandidateProfileController {

    private final CandidateProfileService profileService;
    private final CandidateCvService cvService;
    private final CandidateCvDetailsService cvDetailsService;

    public CandidateProfileController(CandidateProfileService profileService,
                                      CandidateCvService cvService,
                                      CandidateCvDetailsService cvDetailsService) {
        this.profileService = profileService;
        this.cvService = cvService;
        this.cvDetailsService = cvDetailsService;
    }

    /**
     * Retrieves the profile of the currently signed-in candidate.
     */
    @GetMapping
    public MyCandidateProfileResponse getMyProfile(@AuthenticationPrincipal UserPrincipal principal) {
        return profileService.getProfile(principal.id());
    }

    /**
     * Upserts the signed-in candidate's details, profile picture, and talent pool CV.
     */
    @PutMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public MyCandidateProfileResponse updateMyProfile(
            @AuthenticationPrincipal UserPrincipal principal,
            @Valid @ModelAttribute UpdateCandidateProfileRequest request) {
        return profileService.updateProfile(principal.id(), request);
    }

    /** Returns structured details extracted from the candidate's active CV. */
    @GetMapping("/cv/details")
    public CandidateCvDetailsResponse getMyCvDetails(@AuthenticationPrincipal UserPrincipal principal) {
        return cvDetailsService.getActiveCvDetails(principal.id());
    }

    /** Saves candidate corrections to the structured details of their active CV. */
    @PutMapping("/cv/details")
    public CandidateCvDetailsResponse updateMyCvDetails(
            @AuthenticationPrincipal UserPrincipal principal,
            @Valid @RequestBody UpdateCandidateCvDetailsRequest request) {
        return cvDetailsService.updateActiveCvDetails(principal.id(), request);
    }

    /**
     * Downloads the active CV of the signed-in candidate securely.
     */
    @GetMapping("/cv/download")
    public ResponseEntity<Resource> downloadMyCv(@AuthenticationPrincipal UserPrincipal principal) {
        CandidateCvService.CvDownloadPayload payload = cvService.loadActiveCvResource(principal.id());

        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(payload.fileName(), StandardCharsets.UTF_8)
                .build();

        ByteArrayResource resource = new ByteArrayResource(payload.data());

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(MediaType.parseMediaType(payload.mimeType()))
                .contentLength(payload.data().length)
                .body(resource);
    }
}

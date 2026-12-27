package com.talentpipe.matching.controller;

import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.matching.RecruiterJobMatchingUseCase;
import com.talentpipe.matching.dto.CvJobMatchListResponse;
import com.talentpipe.matching.dto.CvJobMatchResponse;
import com.talentpipe.security.Authorities;
import com.talentpipe.security.Permission;
import com.talentpipe.security.RequireCompanyMember;
import com.talentpipe.security.UserPrincipal;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Recruiter endpoints comparing eligible CVs (applicants or active Talent Pool members)
 * against a company's published job vacancy using {@code pgvector} cosine similarity.
 */
@RestController
@RequestMapping("/api/v1/jobs/{jobId}")
public class JobCvMatchController {

    private final RecruiterJobMatchingUseCase matchingUseCase;

    public JobCvMatchController(RecruiterJobMatchingUseCase matchingUseCase) {
        this.matchingUseCase = matchingUseCase;
    }

    @RequireCompanyMember
    @GetMapping("/cv-matches")
    public CvJobMatchListResponse rankCvs(Authentication authentication,
                                          @PathVariable("jobId") UUID jobId,
                                          @RequestParam(name = "limit", defaultValue = "20") int limit) {
        return matchingUseCase.rankCvs(viewerOf(authentication), jobId, limit);
    }

    @RequireCompanyMember
    @GetMapping("/cvs/{cvId}/match")
    public CvJobMatchResponse compareCv(Authentication authentication,
                                        @PathVariable("jobId") UUID jobId,
                                        @PathVariable("cvId") UUID cvId) {
        return matchingUseCase.compareCv(viewerOf(authentication), jobId, cvId);
    }

    private static VacancyViewer viewerOf(Authentication authentication) {
        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        return new VacancyViewer(
                principal.tenantId(),
                principal.id(),
                Authorities.has(authentication, Permission.JOBS_VIEW_ALL));
    }
}

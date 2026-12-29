package com.talentpipe.matching.controller;

import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.matching.RecruiterJobMatchingUseCase;
import com.talentpipe.matching.dto.CvJobMatchListResponse;
import com.talentpipe.matching.dto.CvJobMatchResponse;
import com.talentpipe.security.Authorities;
import com.talentpipe.security.BoundedInMemoryRateLimitStore;
import com.talentpipe.security.Permission;
import com.talentpipe.security.RateLimitStore;
import com.talentpipe.security.RequireCompanyMember;
import com.talentpipe.security.UserPrincipal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Recruiter endpoints comparing eligible CVs against a published job vacancy.
 * Scoped with {@code applications.view.all} (matching applicant visibility) and
 * throttled per caller to deter similarity-score probing and pgvector load spikes.
 */
@RestController
@RequestMapping("/api/v1/jobs/{jobId}")
public class JobCvMatchController {

    private static final int MAX_REQUESTS_PER_MINUTE = 30;

    private final RecruiterJobMatchingUseCase matchingUseCase;
    private final RateLimitStore rateLimitStore =
            new BoundedInMemoryRateLimitStore(MAX_REQUESTS_PER_MINUTE, Duration.ofMinutes(1));

    public JobCvMatchController(RecruiterJobMatchingUseCase matchingUseCase) {
        this.matchingUseCase = matchingUseCase;
    }

    @RequireCompanyMember
    @GetMapping("/cv-matches")
    public CvJobMatchListResponse rankCvs(Authentication authentication,
                                          @PathVariable("jobId") UUID jobId,
                                          @RequestParam(name = "limit", defaultValue = "20") int limit) {
        enforceRateLimit(authentication);
        return matchingUseCase.rankCvs(viewerOf(authentication), jobId, limit);
    }

    @RequireCompanyMember
    @GetMapping("/cvs/{cvId}/match")
    public CvJobMatchResponse compareCv(Authentication authentication,
                                        @PathVariable("jobId") UUID jobId,
                                        @PathVariable("cvId") UUID cvId) {
        enforceRateLimit(authentication);
        return matchingUseCase.compareCv(viewerOf(authentication), jobId, cvId);
    }

    private void enforceRateLimit(Authentication authentication) {
        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        String key = principal.tenantId() + ":" + principal.id();
        if (!rateLimitStore.tryAcquire(key, Instant.now())) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many matching requests. Please wait and try again.");
        }
    }

    private static VacancyViewer viewerOf(Authentication authentication) {
        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        return new VacancyViewer(
                principal.tenantId(),
                principal.id(),
                Authorities.has(authentication, Permission.APPLICATIONS_VIEW_ALL));
    }
}

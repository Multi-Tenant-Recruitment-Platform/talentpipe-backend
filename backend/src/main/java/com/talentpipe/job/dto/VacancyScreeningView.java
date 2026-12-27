package com.talentpipe.job.dto;

import java.util.UUID;

/**
 * Recruiter-facing view metadata for listing or managing a vacancy's applications,
 * returned only after {@code VacancyAccess} confirms visibility.
 *
 * @param jobId           the authorized vacancy id
 * @param blindModeActive whether human reviewers should see masked applicant identities
 * @param autoThreshold   optional auto-shortlist score threshold (0-100)
 * @param manualThreshold optional manual-review score threshold (0-100)
 */
public record VacancyScreeningView(
        UUID jobId,
        boolean blindModeActive,
        Integer autoThreshold,
        Integer manualThreshold
) {
}

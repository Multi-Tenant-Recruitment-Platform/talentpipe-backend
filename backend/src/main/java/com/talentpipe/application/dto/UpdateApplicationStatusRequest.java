package com.talentpipe.application.dto;

import com.talentpipe.application.entity.ApplicationStatus;
import jakarta.validation.constraints.NotNull;

/**
 * @param version the application's version when the recruiter opened it; a decision made on a
 *                stale copy is refused (409). Null skips the check.
 */
public record UpdateApplicationStatusRequest(@NotNull ApplicationStatus status, Long version) {

    public UpdateApplicationStatusRequest(ApplicationStatus status) {
        this(status, null);
    }
}

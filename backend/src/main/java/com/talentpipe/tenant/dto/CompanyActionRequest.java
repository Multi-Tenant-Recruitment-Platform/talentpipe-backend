package com.talentpipe.tenant.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Platform-admin request to suspend or reactivate a company, with the required reason. */
public record CompanyActionRequest(
        @NotBlank(message = "Give a reason for this action.")
        @Size(max = 500, message = "Keep the reason to 500 characters or fewer.")
        String reason) {
}

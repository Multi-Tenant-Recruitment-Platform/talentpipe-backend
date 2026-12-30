package com.talentpipe.application.dto;

import com.talentpipe.application.entity.ReviewStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request body for overriding an automated screening decision with a mandatory written reason.
 */
public record OverrideDecisionRequest(
        @NotNull(message = "Choose a target decision.")
        ReviewStatus targetStatus,

        @NotNull(message = "Send the application version you are viewing.")
        Long version,

        @NotBlank(message = "Provide a reason for overriding this decision.")
        @Size(max = 500, message = "Reason must be 500 characters or fewer.")
        String reason) {
}

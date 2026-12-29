package com.talentpipe.candidate.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ConfirmEmailChangeRequest(

        @NotBlank(message = "This confirmation link is incomplete.")
        @Size(max = 256, message = "Invalid confirmation token.")
        String token
) {
}

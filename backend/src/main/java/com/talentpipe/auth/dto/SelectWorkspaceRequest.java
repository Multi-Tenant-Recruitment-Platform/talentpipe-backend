package com.talentpipe.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** Second step of a sign-in whose credentials matched several accounts. */
public record SelectWorkspaceRequest(

        @NotBlank(message = "Sign in again to choose a workspace.")
        @Size(max = 256, message = "Invalid selection token.")
        String selectionToken,

        @NotNull(message = "Choose the account you want to sign in to.")
        UUID accountId
) {
}

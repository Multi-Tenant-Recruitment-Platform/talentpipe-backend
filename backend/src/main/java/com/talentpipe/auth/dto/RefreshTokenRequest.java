package com.talentpipe.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body for POST /auth/refresh and POST /auth/logout. */
public record RefreshTokenRequest(

        @NotBlank(message = "refreshToken is required")
        @Size(max = 2048, message = "Invalid refresh token.")
        String refreshToken
) {
}

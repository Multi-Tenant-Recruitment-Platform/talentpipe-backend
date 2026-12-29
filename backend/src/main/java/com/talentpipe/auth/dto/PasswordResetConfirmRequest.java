package com.talentpipe.auth.dto;

import com.talentpipe.common.util.MaxUtf8Bytes;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Request body for confirming a password reset (PB-008). */
public record PasswordResetConfirmRequest(

        @NotBlank(message = "This reset link is incomplete. Open the link from your email again.")
        @Size(max = 256, message = "Invalid reset token.")
        String token,

        @NotBlank(message = "Choose a new password.")
        @Size(min = 8, max = 72, message = "Use a password of 8 to 72 characters.")
        @MaxUtf8Bytes(value = 72, message = "Password must not exceed 72 bytes.")
        String newPassword
) {
}

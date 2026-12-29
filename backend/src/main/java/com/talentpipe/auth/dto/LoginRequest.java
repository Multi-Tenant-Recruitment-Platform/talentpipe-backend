package com.talentpipe.auth.dto;

import com.talentpipe.common.util.MaxUtf8Bytes;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Login credentials (PB-007). Tenant identity never comes from a request body.
 */
public record LoginRequest(

        @NotBlank(message = "Enter your email address.")
        @Email(message = "Enter a valid email address, like you@company.com.")
        @Size(max = 255, message = "Keep the email address to 255 characters or fewer.")
        String email,

        @NotBlank(message = "Enter your password.")
        @Size(max = 72, message = "Keep the password to 72 characters or fewer.")
        @MaxUtf8Bytes(value = 72, message = "Password must not exceed 72 bytes.")
        String password
) {
}

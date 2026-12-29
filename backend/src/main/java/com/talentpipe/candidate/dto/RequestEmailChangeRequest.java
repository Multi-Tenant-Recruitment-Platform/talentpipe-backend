package com.talentpipe.candidate.dto;

import com.talentpipe.common.util.MaxUtf8Bytes;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RequestEmailChangeRequest(

        @NotBlank(message = "Enter your new email address.")
        @Email(message = "Enter a valid email address.")
        @Size(max = 255, message = "Keep the email address to 255 characters or fewer.")
        String newEmail,

        @NotBlank(message = "Enter your current password.")
        @Size(max = 72, message = "Password must not exceed 72 characters.")
        @MaxUtf8Bytes(value = 72, message = "Password must not exceed 72 bytes.")
        String currentPassword
) {
}

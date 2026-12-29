package com.talentpipe.auth.dto;

import com.talentpipe.common.util.MaxUtf8Bytes;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Accepts an invitation by setting the account's first password (PB-003 / PB-004). */
public record AcceptInviteRequest(

        @NotBlank(message = "This invitation link is incomplete. Open the link from your email again.")
        @Size(max = 256, message = "Invalid invitation token.")
        String token,

        @NotBlank(message = "Choose a password.")
        @Size(min = 8, max = 72, message = "Use a password of 8 to 72 characters.")
        @MaxUtf8Bytes(value = 72, message = "Password must not exceed 72 bytes.")
        String password
) {
}

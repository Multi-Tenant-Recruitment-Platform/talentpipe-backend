package com.talentpipe.auth.dto;

/**
 * Internal result of a successful sign-in or refresh: the JSON body returned
 * to the caller plus the raw refresh token the controller places in the
 * HttpOnly cookie. Never serialized as-is.
 */
public record AuthResult(AuthResponse response, String refreshToken) {
}

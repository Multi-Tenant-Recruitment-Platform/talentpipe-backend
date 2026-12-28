package com.talentpipe.auth.dto;

/**
 * Successful authentication result (login, workspace selection and refresh).
 *
 * <p>The refresh token never appears in this body: it is delivered only in an
 * HttpOnly, Secure, SameSite cookie so JavaScript (and therefore XSS) cannot
 * read it.</p>
 *
 * @param accessToken short-lived JWT for the Authorization header
 * @param expiresIn   access-token lifetime in seconds
 * @param user        the authenticated user's profile
 */
public record AuthResponse(
        String accessToken,
        long expiresIn,
        UserResponse user
) {
}

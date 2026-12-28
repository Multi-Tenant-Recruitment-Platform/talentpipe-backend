package com.talentpipe.auth.service;

import com.talentpipe.security.JwtTokenProvider;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * Builds the cookie that carries the refresh token. The browser stores it
 * beyond JavaScript's reach (HttpOnly), sends it only to the auth endpoints
 * that need it (Path=/api/v1/auth), and never sends it cross-site
 * (SameSite=Strict). Secure is on by default; local environments on plain HTTP
 * can opt out with COOKIE_SECURE=false.
 */
@Component
public class RefreshTokenCookies {

    public static final String COOKIE_NAME = "refresh_token";
    public static final String COOKIE_PATH = "/api/v1/auth";

    private final JwtTokenProvider jwtTokenProvider;
    private final boolean secure;

    public RefreshTokenCookies(JwtTokenProvider jwtTokenProvider,
                               @Value("${talentpipe.security.cookie.secure:true}") boolean secure) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.secure = secure;
    }

    /** Cookie carrying a freshly issued refresh token, living as long as the token itself. */
    public ResponseCookie issue(String rawRefreshToken) {
        return base(rawRefreshToken)
                .maxAge(jwtTokenProvider.getRefreshTokenTtl())
                .build();
    }

    /** Cookie that tells the browser to forget the refresh token immediately. */
    public ResponseCookie clear() {
        return base("")
                .maxAge(Duration.ZERO)
                .build();
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(COOKIE_NAME, value)
                .httpOnly(true)
                .secure(secure)
                .sameSite("Strict")
                .path(COOKIE_PATH);
    }
}

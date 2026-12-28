package com.talentpipe.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.talentpipe.security.JwtTokenProvider;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseCookie;

class RefreshTokenCookiesTest {

    private final JwtTokenProvider jwt = mock(JwtTokenProvider.class);

    @BeforeEach
    void sevenDayRefreshTtl() {
        when(jwt.getRefreshTokenTtl()).thenReturn(Duration.ofDays(7));
    }

    @Test
    void issueSetsASecureHttpOnlyStrictCookieScopedToAuth() {
        ResponseCookie cookie = new RefreshTokenCookies(jwt, true).issue("raw-token");

        assertThat(cookie.getName()).isEqualTo(RefreshTokenCookies.COOKIE_NAME);
        assertThat(cookie.getValue()).isEqualTo("raw-token");
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.isSecure()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo("Strict");
        assertThat(cookie.getPath()).isEqualTo(RefreshTokenCookies.COOKIE_PATH);
        assertThat(cookie.getMaxAge()).isEqualTo(Duration.ofDays(7));
    }

    @Test
    void secureAttributeCanBeDisabledForPlainHttpLocalDevelopment() {
        ResponseCookie cookie = new RefreshTokenCookies(jwt, false).issue("raw-token");

        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.isSecure()).isFalse();
    }

    @Test
    void clearExpiresTheCookieImmediately_withTheSameScope() {
        ResponseCookie cookie = new RefreshTokenCookies(jwt, true).clear();

        assertThat(cookie.getName()).isEqualTo(RefreshTokenCookies.COOKIE_NAME);
        assertThat(cookie.getValue()).isEmpty();
        assertThat(cookie.getMaxAge()).isEqualTo(Duration.ZERO);
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.isSecure()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo("Strict");
        assertThat(cookie.getPath()).isEqualTo(RefreshTokenCookies.COOKIE_PATH);
    }
}

package com.talentpipe.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.auth.dto.AuthResponse;
import com.talentpipe.auth.dto.AuthResult;
import com.talentpipe.auth.dto.LoginRequest;
import com.talentpipe.auth.dto.SelectWorkspaceRequest;
import com.talentpipe.auth.dto.UserResponse;
import com.talentpipe.auth.service.AuthService;
import com.talentpipe.auth.service.EmailVerificationService;
import com.talentpipe.auth.service.InvitationService;
import com.talentpipe.auth.service.PasswordResetService;
import com.talentpipe.auth.service.RefreshTokenCookies;
import com.talentpipe.candidate.service.CandidateAuthService;
import com.talentpipe.candidate.service.CandidateVerificationService;
import com.talentpipe.common.exception.InvalidTokenException;
import com.talentpipe.security.JwtTokenProvider;
import com.talentpipe.tenant.service.TenantService;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletResponse;

class AuthControllerTest {

    private final AuthService authService = mock(AuthService.class);
    private final JwtTokenProvider jwt = mock(JwtTokenProvider.class);
    private final AuthController controller = new AuthController(
            authService,
            mock(EmailVerificationService.class),
            mock(CandidateVerificationService.class),
            mock(CandidateAuthService.class),
            mock(PasswordResetService.class),
            mock(InvitationService.class),
            mock(TenantService.class),
            new RefreshTokenCookies(jwt, true));

    @BeforeEach
    void refreshTtl() {
        when(jwt.getRefreshTokenTtl()).thenReturn(Duration.ofDays(7));
    }

    private static AuthResult result(String refreshToken) {
        return new AuthResult(new AuthResponse("access-token", 900, mock(UserResponse.class)), refreshToken);
    }

    @Test
    void loginReturnsTheBodyWithoutRefreshToken_andSetsTheCookie() {
        LoginRequest request = mock(LoginRequest.class);
        when(authService.login("acme", request)).thenReturn(result("refresh-1"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<AuthResponse> answer = controller.login("acme", request, response);

        assertThat(answer.getStatusCode().value()).isEqualTo(200);
        assertThat(answer.getBody()).isNotNull();
        assertThat(answer.getBody().accessToken()).isEqualTo("access-token");
        assertThat(answer.getBody().expiresIn()).isEqualTo(900);
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE))
                .contains("refresh_token=refresh-1")
                .contains("HttpOnly")
                .contains("Secure")
                .contains("SameSite=Strict")
                .contains("Path=/api/v1/auth");
    }

    @Test
    void selectingAWorkspaceSetsTheSameSecureCookie() {
        SelectWorkspaceRequest request = mock(SelectWorkspaceRequest.class);
        when(authService.selectWorkspace(request)).thenReturn(result("refresh-2"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<AuthResponse> answer = controller.selectWorkspace(request, response);

        assertThat(answer.getBody().accessToken()).isEqualTo("access-token");
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).contains("refresh_token=refresh-2");
    }

    @Test
    void refreshReadsTheCookieAndRotatesIt() {
        when(authService.refresh("old-cookie")).thenReturn(result("new-cookie"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        ResponseEntity<AuthResponse> answer = controller.refresh("old-cookie", response);

        verify(authService).refresh("old-cookie");
        assertThat(answer.getBody().accessToken()).isEqualTo("access-token");
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE))
                .contains("refresh_token=new-cookie")
                .contains("HttpOnly");
    }

    @Test
    void refreshWithoutACookieIsUnauthorized() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(() -> controller.refresh(null, response))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("missing");
        assertThatThrownBy(() -> controller.refresh("   ", response))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void logoutRevokesThePresentedCookieAndClearsIt() {
        ResponseEntity<Void> answer = controller.logout("refresh-3");

        verify(authService).logout("refresh-3");
        assertThat(answer.getStatusCode().value()).isEqualTo(204);
        assertThat(answer.getHeaders().getFirst(HttpHeaders.SET_COOKIE))
                .contains("refresh_token=")
                .contains("Max-Age=0")
                .contains("HttpOnly");
    }

    @Test
    void logoutWithoutACookieStillSucceedsAndClearsTheCookie() {
        ResponseEntity<Void> answer = controller.logout(null);

        verify(authService, never()).logout(org.mockito.ArgumentMatchers.any());
        assertThat(answer.getStatusCode().value()).isEqualTo(204);
        assertThat(answer.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).contains("Max-Age=0");
    }

    @Test
    void meReturnsTheFreshProfileOfTheAuthenticatedPrincipal() {
        UUID userId = UUID.randomUUID();
        UserResponse profile = mock(UserResponse.class);
        com.talentpipe.security.UserPrincipal principal = new com.talentpipe.security.UserPrincipal(
                userId, UUID.randomUUID(), "COMPANY_ADMIN", "ada@acme.io");
        when(authService.getCurrentUser(userId)).thenReturn(profile);

        assertThat(controller.me(principal)).isSameAs(profile);
    }
}

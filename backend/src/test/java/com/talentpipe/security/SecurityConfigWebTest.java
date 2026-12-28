package com.talentpipe.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.autoconfigure.availability.AvailabilityHealthContributorAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.availability.AvailabilityProbesAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.endpoint.EndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.endpoint.web.WebEndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.health.HealthContributorAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.health.HealthEndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.web.server.ManagementContextAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.web.servlet.ServletManagementContextAutoConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.availability.ApplicationAvailabilityAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The production {@link SecurityConfig}, loaded in a web slice with the
 * actuator's health endpoint and no database.
 *
 * <p>Controller slice tests use a stand-in security configuration
 * ({@code WebMvcSecurityTestConfig}), because they test controllers. This
 * test is about the real rules, the ones the full-stack integration tests
 * cover too, and it runs wherever unit tests run.</p>
 */
@WebMvcTest(
        controllers = SecurityConfigWebTest.ProbeController.class,
        properties = {
                // The readiness group includes the database, which a web slice has none of.
                "management.endpoint.health.validate-group-membership=false",
                "talentpipe.security.login-rate-limit.max-per-minute=3"
        })
@Import({SecurityConfig.class, SecurityErrorWriter.class, RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class, SecurityConfigWebTest.ProbeController.class})
@ImportAutoConfiguration({
        EndpointAutoConfiguration.class,
        WebEndpointAutoConfiguration.class,
        HealthContributorAutoConfiguration.class,
        HealthEndpointAutoConfiguration.class,
        ApplicationAvailabilityAutoConfiguration.class,
        AvailabilityHealthContributorAutoConfiguration.class,
        AvailabilityProbesAutoConfiguration.class,
        ManagementContextAutoConfiguration.class,
        ServletManagementContextAutoConfiguration.class
})
class SecurityConfigWebTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private org.springframework.web.cors.CorsConfigurationSource corsConfigurationSource;

    @MockitoBean
    private JwtTokenProvider jwtTokenProvider;

    @MockitoBean
    private PermissionResolver permissionResolver;

    @Test
    void theHealthProbesAnswerWithoutAToken() throws Exception {
        for (String probe : new String[] {"/actuator/health/liveness", "/actuator/health/readiness"}) {
            mvc.perform(get(probe))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UP"))
                    .andExpect(jsonPath("$.components").doesNotExist());
        }
    }

    @Test
    void otherActuatorPathsNeedAToken() throws Exception {
        for (String path : new String[] {"/actuator", "/actuator/env", "/actuator/beans", "/actuator/heapdump"}) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void theApiNeedsAToken() throws Exception {
        mvc.perform(get("/api/v1/probe"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void publicPathsAreOpen_andCarryARestrictiveCsp() throws Exception {
        mvc.perform(get("/api/v1/public/probe"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy",
                        org.hamcrest.Matchers.containsString("default-src 'none'")))
                .andExpect(header().string("Content-Security-Policy",
                        org.hamcrest.Matchers.containsString("frame-ancestors 'none'")));
    }

    @Test
    void refreshAndLogoutUseTheCookieAndAreReachableWithoutABearerToken() throws Exception {
        mvc.perform(post("/api/v1/auth/refresh")).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/auth/logout")).andExpect(status().isNotFound());
    }

    @Test
    void corsAllowsCredentialsOnlyForConfiguredOrigins() {
        org.springframework.web.cors.CorsConfigurationSource source = corsConfigurationSource;
        org.springframework.web.cors.CorsConfiguration config =
                source.getCorsConfiguration(new org.springframework.mock.web.MockHttpServletRequest("GET", "/api/v1/jobs"));
        org.assertj.core.api.Assertions.assertThat(config).isNotNull();
        org.assertj.core.api.Assertions.assertThat(config.getAllowCredentials()).isTrue();
        org.assertj.core.api.Assertions.assertThat(config.getAllowedOrigins()).containsExactly("http://localhost:5173");
    }

    @Test
    void loginAttemptsAreRateLimited() throws Exception {
        for (int attempt = 1; attempt <= 3; attempt++) {
            mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().is4xxClientError())
                    .andExpect(result -> assertThat(result.getResponse().getStatus()).isNotEqualTo(429));
        }
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isTooManyRequests());
    }

    /** Each of these creates accounts, sends mail or tests a token, so none may be hammered. */
    @ParameterizedTest
    @ValueSource(strings = {
            "/api/v1/auth/register", "/api/v1/auth/verify-email", "/api/v1/auth/password-reset/confirm",
            "/api/v1/auth/accept-invite", "/api/v1/public/candidates/register"})
    void publicAccountEndpointsAreRateLimited(String path) throws Exception {
        String ip = "10.1.1." + Math.floorMod(path.hashCode(), 250);
        for (int attempt = 1; attempt <= 3; attempt++) {
            mvc.perform(post(path).with(from(ip)).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(result -> assertThat(result.getResponse().getStatus()).isNotEqualTo(429));
        }
        mvc.perform(post(path).with(from(ip)).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isTooManyRequests());
    }

    private static RequestPostProcessor from(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    @RestController
    static class ProbeController {

        @GetMapping("/api/v1/probe")
        String probe() {
            return "ok";
        }

        @GetMapping("/api/v1/public/probe")
        String publicProbe() {
            return "ok";
        }
    }
}

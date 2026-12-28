package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * End-to-end tests for S10-BE1.1: platform-admin company listing, suspension
 * and reactivation (with reasons/history), immediate blocking of staff and
 * public visibility, and refusal for every other role.
 */
@SuppressWarnings("unchecked")
class PlatformCompanyControlsIntegrationTest extends AbstractJobIntegrationTest {

    @Autowired
    private PasswordEncoder passwordEncoder;

    private Workspace acme;
    private Workspace globex;
    private String superAdminToken;
    private Object acmeJob;

    @BeforeEach
    void companiesAndPlatformAdmin() {
        acme = newWorkspace("Acme Corp");
        globex = newWorkspace("Globex Ltd");
        acmeJob = createPublished(acme.adminToken(), "Acme Backend Engineer").get("id");
        createPublished(globex.adminToken(), "Globex Data Engineer");
        superAdminToken = superAdmin();
    }

    @Test
    void everyOtherRoleIsRefusedAndPlatformAdminSeesNoCandidateDetails() {
        String recruiter = newMemberWithRole(acme, roleId(acme, "Recruiter")).token();
        String interviewer = newMemberWithRole(acme, roleId(acme, "Interviewer")).token();
        String candidate = newCandidate();
        for (String token : List.of(acme.adminToken(), recruiter, interviewer, candidate)) {
            assertThat(statusOf(HttpMethod.GET, "/api/v1/platform/companies", token))
                    .isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(call(HttpMethod.POST, "/api/v1/platform/companies/" + acme.tenantId() + "/suspend",
                    token, Map.of("reason", "Not allowed")).getStatusCode())
                    .isEqualTo(HttpStatus.FORBIDDEN);
        }

        ResponseEntity<List<Map<String, Object>>> listed =
                callForList("/api/v1/platform/companies", superAdminToken);
        assertThat(listed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listed.getBody()).extracting(row -> row.get("name"))
                .contains("Acme Corp", "Globex Ltd");
        assertThat(listed.getBody()).allSatisfy(row -> {
            assertThat(row).containsKeys("id", "name", "subdomain", "status", "lastAction", "lastReason")
                    .doesNotContainKeys("candidate", "candidates", "email", "members", "passwordHash");
        });
        assertThat(statusOf(HttpMethod.GET, "/api/v1/applications/tenant", superAdminToken))
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void suspendBlocksSignInExistingSessionsAndPublicVisibility_andReactivateRestoresEverything() {
        ResponseEntity<Map<String, Object>> before = loginResponse(acme.subdomain(), adminEmail(acme), PASSWORD);
        assertThat(before.getStatusCode()).isEqualTo(HttpStatus.OK);
        String refreshCookie = before.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        if (refreshCookie != null) {
            refreshCookie = refreshCookie.split(";", 2)[0];
        }

        assertThat(call(HttpMethod.POST, "/api/v1/platform/companies/" + acme.tenantId() + "/suspend",
                superAdminToken, Map.of("reason", "   ")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.POST, "/api/v1/platform/companies/" + UUID.randomUUID() + "/suspend",
                superAdminToken, Map.of("reason", "Unknown")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        ResponseEntity<Map<String, Object>> suspended = call(HttpMethod.POST,
                "/api/v1/platform/companies/" + acme.tenantId() + "/suspend", superAdminToken,
                Map.of("reason", "Verify billing details"));
        assertThat(suspended.getStatusCode()).as("suspend: %s", suspended.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(suspended.getBody()).containsEntry("status", "SUSPENDED")
                .containsEntry("lastAction", "SUSPENDED")
                .containsEntry("lastReason", "Verify billing details");
        assertThat(suspended.getBody().get("lastActorId")).isNotNull();

        // Suspended staff cannot sign in, refresh, or continue using their old token.
        ResponseEntity<Map<String, Object>> loginWhileSuspended =
                loginResponse(acme.subdomain(), adminEmail(acme), PASSWORD);
        assertThat(loginWhileSuspended.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(loginWhileSuspended.getBody()).containsEntry("code", "TENANT_SUSPENDED");
        assertThat(statusOf(HttpMethod.GET, "/api/v1/applications/tenant", acme.adminToken()))
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(statusOf(HttpMethod.GET, "/api/v1/auth/me", acme.adminToken()))
                .isEqualTo(HttpStatus.FORBIDDEN);
        ResponseEntity<Map<String, Object>> refreshed = refreshResponse(refreshCookie, before.getBody());
        assertThat(refreshed.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Every public trace of the suspended company is hidden; Globex remains visible.
        assertThat(publicJobTitles()).contains("Globex Data Engineer").doesNotContain("Acme Backend Engineer");
        assertThat(statusOf(HttpMethod.GET, "/api/v1/public/jobs/" + acmeJob, null))
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(statusOf(HttpMethod.GET, "/api/v1/public/companies/" + acme.subdomain(), null))
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(statusOf(HttpMethod.GET, "/api/v1/public/companies/" + globex.subdomain(), null))
                .isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.POST, "/api/v1/platform/companies/" + acme.tenantId() + "/suspend",
                superAdminToken, Map.of("reason", "Again")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // Reactivate restores access with no data lost, and records the second action.
        assertThat(call(HttpMethod.POST, "/api/v1/platform/companies/" + acme.tenantId() + "/reactivate",
                superAdminToken, Map.of("reason", "")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ResponseEntity<Map<String, Object>> reactivated = call(HttpMethod.POST,
                "/api/v1/platform/companies/" + acme.tenantId() + "/reactivate", superAdminToken,
                Map.of("reason", "Billing resolved"));
        assertThat(reactivated.getStatusCode()).as("reactivate: %s", reactivated.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(reactivated.getBody()).containsEntry("status", "ACTIVE")
                .containsEntry("lastAction", "REACTIVATED")
                .containsEntry("lastReason", "Billing resolved");
        assertThat(call(HttpMethod.POST, "/api/v1/platform/companies/" + acme.tenantId() + "/reactivate",
                superAdminToken, Map.of("reason", "Again")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        assertThat(loginResponse(acme.subdomain(), adminEmail(acme), PASSWORD).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(statusOf(HttpMethod.GET, "/api/v1/applications/tenant", acme.adminToken()))
                .isEqualTo(HttpStatus.OK);
        assertThat(statusOf(HttpMethod.GET, "/api/v1/auth/me", acme.adminToken()))
                .isEqualTo(HttpStatus.OK);
        assertThat(publicJobTitles()).contains("Acme Backend Engineer", "Globex Data Engineer");
        assertThat(statusOf(HttpMethod.GET, "/api/v1/public/jobs/" + acmeJob, null))
                .isEqualTo(HttpStatus.OK);
        assertThat(statusOf(HttpMethod.GET, "/api/v1/public/companies/" + acme.subdomain(), null))
                .isEqualTo(HttpStatus.OK);

        ResponseEntity<List<Map<String, Object>>> history = callForList(
                "/api/v1/platform/companies/" + acme.tenantId() + "/history", superAdminToken);
        assertThat(history.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(history.getBody()).extracting(row -> row.get("action"))
                .containsExactly("REACTIVATED", "SUSPENDED");
        assertThat(history.getBody()).extracting(row -> row.get("reason"))
                .containsExactly("Billing resolved", "Verify billing details");
        assertThat(history.getBody()).allSatisfy(row -> assertThat(row.get("actorUserId")).isNotNull());
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM company_suspension_log WHERE tenant_id = ?", Long.class, acme.tenantId()))
                .isEqualTo(2L);
    }

    // ---------------------------------------------------------------- helpers

    private String superAdmin() {
        String email = "platform-" + UUID.randomUUID().toString().substring(0, 8) + "@talentpipe.test";
        jdbc.update("""
                INSERT INTO users (id, role_id, email, password_hash, first_name, last_name, status,
                                   created_at, updated_at)
                SELECT ?, id, ?, ?, 'Platform', 'Admin', 'ACTIVE', now(), now()
                FROM roles WHERE name = 'SUPER_ADMIN'
                """, UUID.randomUUID(), email, passwordEncoder.encode(PASSWORD));
        ResponseEntity<Map<String, Object>> login = loginResponse(null, email, PASSWORD);
        assertThat(login.getStatusCode()).as("platform login: %s", login.getBody()).isEqualTo(HttpStatus.OK);
        return (String) login.getBody().get("accessToken");
    }

    private String adminEmail(Workspace workspace) {
        return "admin@" + workspace.subdomain() + ".io";
    }

    private String newCandidate() {
        String email = "cand-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        String nic = String.format("2000%03d%05d", 1 + Math.abs(UUID.randomUUID().hashCode()) % 366,
                Math.abs(UUID.randomUUID().hashCode()) % 100000);
        call(HttpMethod.POST, "/api/v1/public/candidates/register", null, Map.of(
                "fullName", "Candidate Person",
                "identityCardNumber", nic,
                "address", "Colombo",
                "contactNumber", "+94 77 123 4567",
                "email", email,
                "password", PASSWORD));
        rest.postForEntity("/api/v1/auth/verify-email",
                json(Map.of("token", tokenIn(emailCapture.lastVerificationLink())), null), String.class);
        emailCapture.clear();
        ResponseEntity<Map<String, Object>> login = loginResponse(null, email, PASSWORD);
        assertThat(login.getStatusCode()).as("candidate login: %s", login.getBody()).isEqualTo(HttpStatus.OK);
        return (String) login.getBody().get("accessToken");
    }

    /**
     * The refresh transport differs across auth versions: older builds return
     * the token in the login body, hardened builds set the refresh cookie.
     * Support both so this test passes before and after the cookie rollout.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private ResponseEntity<Map<String, Object>> refreshResponse(String refreshCookie,
                                                                Map<String, Object> loginBody) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<?> entity;
        if (refreshCookie != null) {
            headers.add(HttpHeaders.COOKIE, refreshCookie);
            entity = new HttpEntity<>(headers);
        } else {
            entity = new HttpEntity<>(Map.of("refreshToken", loginBody.get("refreshToken")), headers);
        }
        return (ResponseEntity) rest.exchange("/api/v1/auth/refresh", HttpMethod.POST, entity, Map.class);
    }

    private List<Object> publicJobTitles() {
        Map<String, Object> page = get("/api/v1/public/jobs").getBody();
        return ((List<Map<String, Object>>) page.get("content")).stream().map(row -> row.get("title")).toList();
    }
}

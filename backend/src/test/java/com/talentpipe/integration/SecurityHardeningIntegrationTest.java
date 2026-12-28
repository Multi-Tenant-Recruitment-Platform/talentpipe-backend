package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.talentpipe.candidate.service.CandidatePhotoService;
import com.talentpipe.integration.TestEmailConfig.CapturingEmailService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

/**
 * S10-BE2.1 security hardening: CSP on API responses, Flyway repair off by
 * default, and candidate photos private to authenticated callers (no public
 * URL or media route).
 */
@Import(TestEmailConfig.class)
@SuppressWarnings({"unchecked", "rawtypes"})
class SecurityHardeningIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private CapturingEmailService emailCapture;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Value("${spring.flyway.repair-on-migrate:true}")
    private boolean flywayRepairOnMigrate;

    @BeforeEach
    void clearEmailCapture() {
        emailCapture.clear();
    }

    @Test
    void apiResponsesCarryAContentSecurityPolicy_andFlywayRepairDefaultsOff() {
        ResponseEntity<String> response = rest.getForEntity("/api/v1/public/jobs", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst("Content-Security-Policy"))
                .contains("default-src 'none'")
                .contains("frame-ancestors 'none'");
        assertThat(flywayRepairOnMigrate).isFalse();
    }

    @Test
    void candidatePhotoIsStoredPrivately_andOnlyReadableByItsSignedInOwner() {
        CandidateAccount owner = registerAndSignInCandidate("owner");
        CandidateAccount stranger = registerAndSignInCandidate("stranger");

        // No photo yet.
        ResponseEntity<Map> before = getJson("/api/v1/candidates/me", owner.accessToken());
        assertThat(before.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(before.getBody().get("photoUrl")).isNull();

        byte[] png = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4};
        ResponseEntity<Map> saved = uploadPhoto(owner, png);
        assertThat(saved.getStatusCode()).as("save: %s", saved.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(saved.getBody().get("photoUrl")).isEqualTo(CandidatePhotoService.OWN_PHOTO_URL);

        // The database stores a private key, never a public URL.
        String storedKey = jdbcTemplate.queryForObject(
                "SELECT photo_url FROM candidates WHERE id = ?", String.class, owner.id());
        assertThat(storedKey).startsWith("candidate/" + owner.id() + "/photos/");
        assertThat(storedKey).doesNotContain("/public/").doesNotContain("http");

        // Anonymous visitors cannot open the photo or the old public path.
        assertThat(statusOf("/api/v1/candidates/me/photo", null)).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(statusOf("/api/v1/public/media/candidate/" + owner.id() + "/photos/avatar.png", null))
                .isEqualTo(HttpStatus.NOT_FOUND);

        // Another signed-in candidate only sees their own (empty) photo.
        assertThat(statusOf("/api/v1/candidates/me/photo", stranger.accessToken()))
                .isEqualTo(HttpStatus.NOT_FOUND);

        // The owner gets the exact bytes with safe headers.
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(owner.accessToken());
        ResponseEntity<byte[]> photo = rest.exchange("/api/v1/candidates/me/photo", HttpMethod.GET,
                new HttpEntity<>(headers), byte[].class);
        assertThat(photo.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(photo.getHeaders().getContentType()).isEqualTo(MediaType.IMAGE_PNG);
        assertThat(photo.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(photo.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(photo.getBody()).isEqualTo(png);
    }

    // ---------------------------------------------------------------- helpers

    private record CandidateAccount(UUID id, String email, String password, String nic, String accessToken) {
    }

    private CandidateAccount registerAndSignInCandidate(String label) {
        String email = label + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        String password = "s3cret-password";
        String nic = String.format("2000%03d%05d", 1 + Math.abs(UUID.randomUUID().hashCode()) % 366,
                Math.abs(UUID.randomUUID().hashCode()) % 100000);
        ResponseEntity<Map> registered = rest.postForEntity("/api/v1/public/candidates/register",
                json(Map.of(
                        "fullName", "Nimal Perera",
                        "identityCardNumber", nic,
                        "address", "Colombo",
                        "contactNumber", "+94 77 123 4567",
                        "email", email,
                        "password", password)),
                Map.class);
        assertThat(registered.getStatusCode()).as("register: %s", registered.getBody())
                .isEqualTo(HttpStatus.CREATED);

        String link = emailCapture.lastVerificationLink();
        String token = link.substring(link.indexOf("token=") + 6);
        ResponseEntity<String> verified = rest.postForEntity("/api/v1/auth/verify-email",
                json(Map.of("token", token)), String.class);
        assertThat(verified.getStatusCode()).isEqualTo(HttpStatus.OK);
        emailCapture.clear();

        ResponseEntity<Map> login = rest.postForEntity("/api/v1/auth/login",
                json(Map.of("email", email, "password", password)), Map.class);
        assertThat(login.getStatusCode()).as("login: %s", login.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(login.getBody()).doesNotContainKey("refreshToken");
        Map<String, Object> user = (Map<String, Object>) login.getBody().get("user");
        return new CandidateAccount(UUID.fromString((String) user.get("id")), email, password, nic,
                (String) login.getBody().get("accessToken"));
    }

    private ResponseEntity<Map> uploadPhoto(CandidateAccount owner, byte[] png) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(owner.accessToken());
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);

        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("fullName", "Nimal Perera");
        form.add("email", owner.email());
        form.add("identityCardNumber", owner.nic());
        form.add("phone", "+94 77 123 4567");
        form.add("addToTalentPool", "false");
        HttpHeaders imageHeaders = new HttpHeaders();
        imageHeaders.setContentType(MediaType.IMAGE_PNG);
        form.add("photo", new HttpEntity<>(new ByteArrayResource(png) {
            @Override
            public String getFilename() {
                return "avatar.png";
            }
        }, imageHeaders));

        return rest.exchange("/api/v1/candidates/me", HttpMethod.PUT,
                new HttpEntity<>(form, headers), Map.class);
    }

    private ResponseEntity<Map> getJson(String path, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), Map.class);
    }

    private HttpStatus statusOf(String path, String token) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return HttpStatus.valueOf(rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class)
                .getStatusCode().value());
    }

    private static HttpEntity<Map<String, Object>> json(Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(body, headers);
    }
}

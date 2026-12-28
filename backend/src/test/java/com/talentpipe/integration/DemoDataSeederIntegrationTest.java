package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;
import com.talentpipe.demo.DemoDataSeeder;
import com.talentpipe.security.Permission;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The demo data loads cleanly through the real services, only once, and the
 * logins in {@code docs/DEMO.md} work the way the presentation relies on.
 */
@ActiveProfiles("demo")
@SuppressWarnings("unchecked")
class DemoDataSeederIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @TempDir
    static Path uploads;

    @DynamicPropertySource
    static void configureUploads(DynamicPropertyRegistry registry) {
        registry.add("talentpipe.storage.upload-dir", () -> uploads.toString());
    }

    @Autowired
    private DemoDataSeeder seeder;

    @Value("${talentpipe.demo.password}")
    private String demoPassword;

    @Test
    void theDemo_loadsOnce_andEveryKindOfLoginWorks() {
        // The seeder already ran at startup; each test starts from an empty database.
        assertThat(seeder.seedIfEmpty()).isTrue();
        assertThat(seeder.seedIfEmpty()).as("second run").isFalse();

        // Applications are spread over the past weeks, and their history with them.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM applications a JOIN application_stage_events e ON e.application_id = a.id
                WHERE (e.event_type = 'SUBMITTED') <> (e.created_at = a.created_at) OR e.created_at < a.created_at
                """, Long.class)).as("events dated apart from their application").isZero();

        // So do the notifications about them, and nobody's bell is full of old news.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM in_app_notifications", Long.class)).isPositive();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM in_app_notifications n JOIN applications a ON a.id = n.application_id
                WHERE (n.type = 'NEW_APPLICATION' AND n.created_at <> a.created_at)
                   OR (n.read_at IS NULL AND n.created_at < now() - interval '4 days')
                """, Long.class)).as("notifications dated apart, or old and unread").isZero();

        // The Owner signs in the way the sign-in modal does (no workspace header).
        Map<String, Object> owner = signIn("dilini.wickramasinghe@lumora.test");
        assertThat((Map<String, Object>) owner.get("user"))
                .containsEntry("roleName", "Owner")
                .containsEntry("tenantName", "Lumora Technologies");
        assertThat((List<String>) ((Map<String, Object>) owner.get("user")).get("permissions"))
                .hasSize(Permission.values().length);

        // The public board: fifteen live adverts from three companies.
        assertThat(get("/api/v1/public/jobs").getBody()).containsEntry("totalElements", 15);

        // An interviewer sees only the vacancies they work on.
        String arjun = (String) signIn("arjun.selvaraj@lumora.test").get("accessToken");
        assertThat(call(HttpMethod.GET, "/api/v1/jobs", arjun, null).getBody()).containsEntry("totalElements", 4);

        // A recruiter sees the whole company's, applicants included.
        String kasun = (String) signIn("kasun.perera@lumora.test").get("accessToken");
        Map<String, Object> lumoraJobs = call(HttpMethod.GET, "/api/v1/jobs", kasun, null).getBody();
        assertThat(lumoraJobs).containsEntry("totalElements", 11);
        assertThat(callForList("/api/v1/applications/tenant", kasun).getBody()).hasSize(13);

        // Lumora's Senior Backend Engineer carries an AI screening profile with 100% weighted skills.
        List<Map<String, Object>> lumoraContent = (List<Map<String, Object>>) lumoraJobs.get("content");
        assertThat(lumoraContent).extracting(job -> job.get("title")).contains("Intern - DevOps");
        Map<String, Object> backendJob = lumoraContent.stream()
                .filter(job -> "Senior Backend Engineer".equals(job.get("title")))
                .findFirst()
                .orElseThrow();
        assertThat(backendJob)
                .containsEntry("aiScreeningEnabled", true)
                .containsEntry("idealMatchingEnabled", true);
        Map<String, Object> profile = call(HttpMethod.GET,
                "/api/v1/jobs/" + backendJob.get("id") + "/screening-profile", kasun, null).getBody();
        assertThat(profile).containsEntry("enabled", true)
                .containsEntry("mustHave", List.of("Java", "Spring Boot", "PostgreSQL"))
                .containsEntry("preferred", List.of("Microservices", "Kafka"))
                .containsEntry("toolsAndTechnologies", List.of("Docker", "Git", "Jenkins"))
                .containsEntry("acceptedDegreeTypes", List.of("Computer Science", "Software Engineering"));
        assertThat((List<Map<String, Object>>) profile.get("criteriaWeights"))
                .extracting(weight -> weight.get("name"), weight -> weight.get("weight"))
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("Java", 0.3),
                        org.assertj.core.groups.Tuple.tuple("Spring Boot", 0.25),
                        org.assertj.core.groups.Tuple.tuple("PostgreSQL", 0.2),
                        org.assertj.core.groups.Tuple.tuple("Microservices", 0.15),
                        org.assertj.core.groups.Tuple.tuple("Kafka", 0.1));

        Map<String, Object> backendApplicants = call(HttpMethod.GET,
                "/api/v1/jobs/" + backendJob.get("id") + "/applicants?sort=score", kasun, null).getBody();
        List<Map<String, Object>> items = (List<Map<String, Object>>) backendApplicants.get("content");
        assertThat(items).hasSize(3);

        // A candidate sees their own applications and can download their seeded PDF CV.
        String ashan = (String) signIn("ashan.gunasekara@mail.test").get("accessToken");
        assertThat(callForList("/api/v1/applications", ashan).getBody()).hasSize(2);
        ResponseEntity<byte[]> cvDownload = rest.exchange(
                "/api/v1/candidates/me/cv/download", HttpMethod.GET, new HttpEntity<>(bearer(ashan)), byte[].class);
        assertThat(cvDownload.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(new String(cvDownload.getBody(), StandardCharsets.US_ASCII)).startsWith("%PDF-1.4");

        // The consultant is in two companies and is a candidate: the picker appears.
        ResponseEntity<Map<String, Object>> consultant =
                loginResponse(null, "sanduni.karunaratne@talentconsult.test", demoPassword);
        assertThat(consultant.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat((List<?>) ((Map<String, Object>) consultant.getBody().get("details")).get("accounts")).hasSize(3);
    }

    private Map<String, Object> signIn(String email) {
        ResponseEntity<Map<String, Object>> response = loginResponse(null, email, demoPassword);
        assertThat(response.getStatusCode()).as("sign-in as %s: %s", email, response.getBody())
                .isEqualTo(HttpStatus.OK);
        return response.getBody();
    }
}

package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.talentpipe.ai.dto.AiScreeningResponse;
import com.talentpipe.ai.dto.AiScreeningResponse.CriterionScore;
import com.talentpipe.integration.ScreeningWorkflowIntegrationTest.MockAiConfig;
import com.talentpipe.integration.ScreeningWorkflowIntegrationTest.MockAiConfig.FakeAiClient;
import com.talentpipe.integration.ScreeningWorkflowIntegrationTest.MockAiConfig.FakeExtractor;
import com.talentpipe.notification.EmailMessage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

/**
 * MRP-393: AI scores act on the application. Threshold boundaries 69/70/79/80
 * choose the right outcome; below the manual threshold the candidate is
 * rejected, kept in the applicant pipeline and sent one email naming the job
 * (escaped, without the score); no candidate details are written to the
 * tenant-scoped notifications table; withdrawn applications never change.
 */
@Import(MockAiConfig.class)
class ActOnAiScoresIntegrationTest extends AbstractJobIntegrationTest {

    @TempDir
    static Path uploads;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("talentpipe.storage.upload-dir", () -> uploads.toString());
        registry.add("talentpipe.ai.screening-mode", () -> "remote");
    }

    @Autowired
    private FakeAiClient ai;

    @Autowired
    private FakeExtractor extractor;

    private Workspace company;

    @BeforeEach
    void resetFakesAndCompany() {
        ai.reset();
        extractor.reset();
        company = newWorkspace("Acme Labs");
    }

    @Test
    void scoresAtTheThresholdBoundaries_takeTheRightDecision() {
        Object jobId = scoredVacancy("Backend Engineer");
        int[] scores = {69, 70, 79, 80};
        String[] names = {"Alpha", "Bravo", "Charlie", "Delta"};
        Candidate[] candidates = new Candidate[scores.length];
        Object[] applicationIds = new Object[scores.length];

        for (int i = 0; i < scores.length; i++) {
            final int score = scores[i];
            ai.answers(req -> response(score));
            candidates[i] = register("Candidate " + names[i]);
            applicationIds[i] = apply(candidates[i], jobId);
            awaitOutcome(applicationIds[i]);
            final String email = candidates[i].email();
            if (score < 70) {
                // Check while this candidate's message is still in the capture: the
                // next registration clears it after verifying their own email.
                await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                    List<EmailMessage> toRejected = messagesTo(email);
                    assertThat(toRejected).hasSize(1);
                    assertThat(toRejected.get(0).subject()).isEqualTo("Update on your application");
                    assertThat(toRejected.get(0).html())
                            .contains("Backend Engineer")
                            .doesNotContain(Integer.toString(score));
                });
            } else {
                assertThat(messagesTo(email)).isEmpty();
            }
        }

        assertOutcome(applicationIds[0], "REJECTED", "REJECTED", "SCREENING");
        assertOutcome(applicationIds[1], "MANUAL_REVIEW", "IN_REVIEW", "SCREENING");
        assertOutcome(applicationIds[2], "MANUAL_REVIEW", "IN_REVIEW", "SCREENING");
        assertOutcome(applicationIds[3], "AUTO_ADVANCED", "SHORTLISTED", "INTERVIEW");

        // Candidate rejection mail is never written to the tenant-scoped table.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE type = 'APPLICATION_REJECTED'",
                Long.class)).isZero();
        for (int i = 0; i < candidates.length; i++) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE recipient = ?",
                    Long.class, candidates[i].email())).isZero();
        }
    }

    @Test
    void aRejectedCandidatesEmail_escapesAHostileJobTitle() {
        Object jobId = scoredVacancy("<script>alert(1)</script> Engineer");
        ai.answers(req -> response(10));
        Candidate candidate = register("Hostile Title");
        Object applicationId = apply(candidate, jobId);
        awaitOutcome(applicationId);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            List<EmailMessage> messages = messagesTo(candidate.email());
            assertThat(messages).hasSize(1);
            assertThat(messages.get(0).html())
                    .doesNotContain("<script>")
                    .contains("Engineer");
        });
    }

    @Test
    void aWithdrawnApplication_isNeverChangedOrEmailed() throws Exception {
        Object jobId = scoredVacancy("Withdrawal Role");
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ai.answers(req -> {
            entered.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return response(10);
        });
        Candidate candidate = register("Withdrawing Candidate");
        Object applicationId = apply(candidate, jobId);
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();

        assertThat(call(HttpMethod.DELETE, "/api/v1/applications/" + applicationId,
                candidate.token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
        release.countDown();

        // Let the released screening task try to record; the withdrawn state must stay untouched.
        Thread.sleep(1000);
        assertOutcome(applicationId, "WITHDRAWN", "WITHDRAWN", "POST_APPLICATION");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM application_stage_events "
                + "WHERE application_id = ?::uuid AND event_type IN ('AI_SCREENED', 'SCREENING_FAILED', 'REJECTED')",
                Long.class, applicationId)).isZero();
        assertThat(messagesTo(candidate.email())).isEmpty();
    }

    // ---------------------------------------------------------------- helpers

    private record Candidate(String fullName, String email, String token) {
    }

    private List<EmailMessage> messagesTo(String email) {
        return emailCapture.messages().stream().filter(message -> email.equals(message.to())).toList();
    }

    private Candidate register(String fullName) {
        String email = fullName.toLowerCase().replaceAll("[^a-z0-9]+", ".") + "-"
                + UUID.randomUUID().toString().substring(0, 6) + "@example.com";
        Object candidateId = call(HttpMethod.POST, "/api/v1/public/candidates/register", null, Map.of(
                "fullName", fullName,
                "identityCardNumber", "200012345678",
                "address", "Colombo",
                "contactNumber", "+94 77 123 4567",
                "email", email,
                "password", PASSWORD)).getBody().get("id");
        rest.postForEntity("/api/v1/auth/verify-email",
                json(Map.of("token", tokenIn(emailCapture.lastVerificationLink())), null), String.class);
        emailCapture.clear();
        String token = (String) loginResponse(null, email, PASSWORD).getBody().get("accessToken");
        uploadCv(token, fullName, email);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "SELECT extraction_status FROM candidate_cvs WHERE candidate_id = ?::uuid AND is_active LIMIT 1",
                String.class, candidateId)).isEqualTo("EXTRACTED"));
        return new Candidate(fullName, email, token);
    }

    private void uploadCv(String token, String fullName, String email) {
        HttpHeaders pdf = new HttpHeaders();
        pdf.setContentType(MediaType.APPLICATION_PDF);
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("fullName", fullName);
        form.add("email", email);
        form.add("identityCardNumber", "200012345678");
        form.add("phone", "+94 77 123 4567");
        form.add("addToTalentPool", "true");
        byte[] bytes = ("%PDF-1.4 Kasun Perera holds a BSc in Computer Science and has seven years of Java "
                + "and Spring Boot experience.").getBytes(StandardCharsets.UTF_8);
        form.add("cv", new HttpEntity<>(new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return "candidate-cv.pdf";
            }
        }, pdf));
        HttpHeaders headers = bearer(token);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        ResponseEntity<String> saved = rest.exchange("/api/v1/candidates/me", HttpMethod.PUT,
                new HttpEntity<>(form, headers), String.class);
        assertThat(saved.getStatusCode()).as("cv upload: %s", saved.getBody()).isEqualTo(HttpStatus.OK);
    }

    private Object scoredVacancy(String title) {
        UUID template = UUID.fromString((String) createTemplate(company.adminToken(),
                templateBody("Screened " + UUID.randomUUID().toString().substring(0, 6), 80, 70, false,
                        standardStages())).get("id"));
        Map<String, Object> body = completeVacancy(title);
        body.put("status", "PUBLISHED");
        body.put("pipelineTemplateId", template);
        body.put("aiScreeningEnabled", true);
        Object jobId = create(company.adminToken(), body).get("id");
        // Every interview round can take candidates once its scorecard exists (V32).
        List<Map<String, Object>> stages = stagesOf(company.adminToken(), jobId).getBody();
        for (Map<String, Object> stage : stages) {
            if ("INTERVIEW".equals(stage.get("stageType"))) {
                ResponseEntity<Map<String, Object>> saved = call(HttpMethod.PUT,
                        "/api/v1/jobs/" + jobId + "/stages/" + stage.get("id") + "/scorecard",
                        company.adminToken(),
                        Map.of("criteria", List.of(Map.of("name", "Technical depth"))));
                assertThat(saved.getStatusCode()).as("scorecard: %s", saved.getBody()).isEqualTo(HttpStatus.OK);
            }
        }
        return jobId;
    }

    private Object apply(Candidate candidate, Object jobId) {
        ResponseEntity<Map<String, Object>> response = call(HttpMethod.POST,
                "/api/v1/applications/jobs/" + jobId, candidate.token(), null);
        assertThat(response.getStatusCode()).as("apply: %s", response.getBody()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().get("id");
    }

    private void awaitOutcome(Object applicationId) {
        await().atMost(Duration.ofSeconds(10)).until(() -> !"PENDING_SCREENING".equals(jdbc.queryForObject(
                "SELECT review_status FROM applications WHERE id = ?::uuid", String.class, applicationId)));
    }

    private void assertOutcome(Object applicationId, String reviewStatus, String status, String stageType) {
        Map<String, Object> row = jdbc.queryForMap("SELECT review_status, status, current_stage_id "
                + "FROM applications WHERE id = ?::uuid", applicationId);
        assertThat(row.get("review_status")).isEqualTo(reviewStatus);
        assertThat(row.get("status")).isEqualTo(status);
        assertThat(jdbc.queryForObject("SELECT stage_type FROM job_stages WHERE id = ?",
                String.class, row.get("current_stage_id"))).isEqualTo(stageType);
    }

    private static AiScreeningResponse response(int score) {
        return new AiScreeningResponse(score, "Summary for the screening.", List.of("Strength"), List.of("Gap"),
                List.of(new CriterionScore("Technical depth", score, "Because of the CV.")), "fake-model", "v1",
                false);
    }
}

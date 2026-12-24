package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.talentpipe.ai.AiScreeningClient;
import com.talentpipe.ai.CvTextExtractor;
import com.talentpipe.ai.ExtractedCvResult;
import com.talentpipe.ai.dto.AiScreeningRequest;
import com.talentpipe.ai.dto.AiScreeningResponse;
import com.talentpipe.ai.dto.AiScreeningResponse.CriterionScore;
import com.talentpipe.application.screening.LostScreeningRecovery;
import com.talentpipe.integration.ScreeningWorkflowIntegrationTest.MockAiConfig.FakeAiClient;
import com.talentpipe.integration.ScreeningWorkflowIntegrationTest.MockAiConfig.FakeExtractor;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

/**
 * End-to-end integration suite for MRP-361: async CV screening on submission,
 * weighted vs unweighted requirement evaluation, sorted paginated recruiter
 * listings, human blind mode masking, manual cache-bypass rescore, and
 * cross-tenant/team authorization boundaries against real PostgreSQL.
 */
@Import(ScreeningWorkflowIntegrationTest.MockAiConfig.class)
@SuppressWarnings("unchecked")
class ScreeningWorkflowIntegrationTest extends AbstractJobIntegrationTest {

    private static final String LONG_CV_TEXT =
            "Kasun Perera holds a BSc in Computer Science from University of Moratuwa. "
            + "Seven years building Java, Spring Boot, Kafka, Docker and PostgreSQL services.";

    @TempDir
    static Path uploads;

    @DynamicPropertySource
    static void configureUploads(DynamicPropertyRegistry registry) {
        registry.add("talentpipe.storage.upload-dir", () -> uploads.toString());
        // Screen submissions through the (faked) AI service; the suite default is 'off'.
        registry.add("talentpipe.ai.screening-mode", () -> "remote");
    }

    @Autowired
    private FakeExtractor extractor;

    @Autowired
    private FakeAiClient aiClient;

    @Autowired
    private LostScreeningRecovery recovery;

    @BeforeEach
    void resetAiFakes() {
        extractor.reset();
        aiClient.reset();
    }

    @Test
    void idealMatchingOn_screensAsynchronouslyWithWeights_andListsSortedByScore() {
        Workspace acme = newWorkspace("Acme");
        Object templateId = createTemplate(acme, true, false);
        Map<String, Object> body = completeVacancy("Backend Lead");
        body.put("status", "PUBLISHED");
        body.put("aiScreeningEnabled", true);
        body.put("pipelineTemplateId", templateId);
        body.put("education", "Bachelor’s degree");
        body.put("toolsAndTechnologies", List.of("Docker", "Git"));
        body.put("idealMatching", Map.of(
                "enabled", true,
                "criteria", List.of(
                        Map.of("category", "TECHNICAL_SKILL", "name", "Java", "weightPercent", 60, "requirement", "MUST_HAVE"),
                        Map.of("category", "TECHNICAL_SKILL", "name", "Kafka", "weightPercent", 40, "requirement", "PREFERRED")),
                "degreeTypes", List.of("Computer Science"),
                "niceToHaveCertifications", List.of("AWS Solutions Architect")));
        Object jobId = create(acme.adminToken(), body).get("id");

        String alice = registerCandidateWithCv("Alice Fernando", "alice@mail.test", "alice-cv");
        String bob = registerCandidateWithCv("Bob Silva", "bob@mail.test", "bob-cv");
        String noCv = registerCandidateWithoutCv("Nocv User", "nocv@mail.test");

        AtomicInteger counter = new AtomicInteger();
        aiClient.answers(req -> scoreResponse(counter.getAndIncrement() == 0 ? 62 : 91, false));

        apply(alice, jobId);
        apply(bob, jobId);
        apply(noCv, jobId);

        await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
            List<Map<String, Object>> content = listApplications(acme.adminToken(), jobId, "sort=score");
            assertThat(content).hasSize(3);
            assertThat((Map<String, Object>) content.get(0).get("screening")).containsEntry("status", "SCORED");
            assertThat((Map<String, Object>) content.get(1).get("screening")).containsEntry("status", "SCORED");
            assertThat((Map<String, Object>) content.get(2).get("screening")).containsEntry("status", "SCORING_FAILED");
        });

        assertThat(aiClient.transactionsSeen()).containsOnly(false);
        assertThat(aiClient.requests()).allSatisfy(req -> {
            assertThat(req.criteriaWeights()).extracting("name", "weight")
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple("Java", 0.6),
                            org.assertj.core.groups.Tuple.tuple("Kafka", 0.4));
            assertThat(req.jobDescription()).contains("Docker").contains("Computer Science");
            assertThat(req.bypassCache()).isFalse();
        });

        List<Map<String, Object>> sortedByScore = listApplications(acme.adminToken(), jobId, "sort=score");
        assertThat(sortedByScore)
                .extracting(item -> ((Map<String, Object>) item.get("screening")).get("overallScore"))
                .containsExactly(91, 62, null);
    }

    @Test
    void idealMatchingOff_screensWithEmptyWeights_andFullUnweightedRequirements() {
        Workspace acme = newWorkspace("Acme");
        Map<String, Object> body = completeVacancy("General Engineer");
        body.put("status", "PUBLISHED");
        body.put("aiScreeningEnabled", true);
        body.put("toolsAndTechnologies", List.of("Terraform"));
        Object jobId = create(acme.adminToken(), body).get("id");

        String candidate = registerCandidateWithCv("Kasun Perera", "kasun@mail.test", "kasun-cv");
        apply(candidate, jobId);

        await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
            List<Map<String, Object>> items = listApplications(acme.adminToken(), jobId, "");
            assertThat(items).hasSize(1);
            assertThat((Map<String, Object>) items.get(0).get("screening")).containsEntry("status", "SCORED");
        });

        assertThat(aiClient.requests()).singleElement().satisfies(req -> {
            assertThat(req.criteriaWeights()).isEmpty();
            assertThat(req.jobDescription())
                    .contains("Required Skills:")
                    .contains("- Java")
                    .contains("Terraform");
        });
    }

    @Test
    void blindMode_masksIdentityUntilOnboard_andReturnsHeldForScorecard() {
        Workspace acme = newWorkspace("Acme");
        Object blindTemplate = createTemplate(acme, false, true);
        Map<String, Object> body = completeVacancy("Blind Engineer");
        body.put("status", "PUBLISHED");
        body.put("aiScreeningEnabled", true);
        body.put("pipelineTemplateId", blindTemplate);
        Object jobId = create(acme.adminToken(), body).get("id");

        String candidate = registerCandidateWithCv("Kasun Perera", "kasun.blind@mail.test", "blind-cv");
        String appId = apply(candidate, jobId);

        await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
            List<Map<String, Object>> items = listApplications(acme.adminToken(), jobId, "");
            assertThat(items).hasSize(1);
            assertThat((Map<String, Object>) items.get(0).get("screening")).containsEntry("status", "SCORED");
        });

        // Held in screening: the interview round has no scorecard yet, and history exposes the hold.
        Map<String, Object> review = review(acme.adminToken(), appId);
        assertThat(screeningHistory(review)).containsEntry("heldForScorecard", true);
        assertMaskedReview(review);
        assertMaskedScreeningRow(listApplications(acme.adminToken(), jobId, "").get(0));
        assertMaskedApplicantRow(applicantsPage(acme.adminToken(), jobId).get(0));

        // Moving the held 80+ applicant to interview records the recruiter's decision.
        List<Map<String, Object>> stages = stagesOf(acme.adminToken(), jobId).getBody();
        Object interviewStage = stageOf(stages, "INTERVIEW");
        assertThat(saveScorecard(acme.adminToken(), jobId, interviewStage, "Problem solving").getStatusCode())
                .isEqualTo(HttpStatus.OK);
        ResponseEntity<Map<String, Object>> movedToInterview = call(HttpMethod.PATCH,
                "/api/v1/applications/" + appId + "/stage", acme.adminToken(),
                Map.of("stageId", interviewStage, "version", applicationVersion(appId)));
        assertThat(movedToInterview.getStatusCode()).as("move: %s", movedToInterview.getBody())
                .isEqualTo(HttpStatus.OK);
        Map<String, Object> interviewApplication =
                (Map<String, Object>) movedToInterview.getBody().get("application");
        assertThat(interviewApplication).containsEntry("reviewStatus", "ADVANCED_BY_RECRUITER")
                .containsEntry("status", "SHORTLISTED");
        assertThat(interviewApplication.get("decidedAt")).isNotNull();

        // Shortlisted at interview is still hidden in every recruiter view.
        assertMaskedReview(review(acme.adminToken(), appId));
        assertMaskedScreeningRow(listApplications(acme.adminToken(), jobId, "").get(0));
        assertMaskedApplicantRow(applicantsPage(acme.adminToken(), jobId).get(0));
    }

    @Test
    void blindMode_revealsIdentityAtOnboardInReviewAndLists() {
        Workspace acme = newWorkspace("Acme");
        Object blindTemplate = createTemplate(acme, false, true);
        Map<String, Object> body = completeVacancy("Blind Engineer");
        body.put("status", "PUBLISHED");
        body.put("aiScreeningEnabled", true);
        body.put("pipelineTemplateId", blindTemplate);
        Object jobId = create(acme.adminToken(), body).get("id");

        String candidate = registerCandidateWithCv("Kasun Perera", "kasun.blind@mail.test", "blind-cv");
        String appId = apply(candidate, jobId);
        await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> assertThat(
                (Map<String, Object>) listApplications(acme.adminToken(), jobId, "").get(0).get("screening"))
                .containsEntry("status", "SCORED"));

        List<Map<String, Object>> stages = stagesOf(acme.adminToken(), jobId).getBody();
        Object onboardStage = stageOf(stages, "ONBOARD");
        ResponseEntity<Map<String, Object>> moved = call(HttpMethod.PATCH,
                "/api/v1/applications/" + appId + "/stage", acme.adminToken(),
                Map.of("stageId", onboardStage, "version", applicationVersion(appId)));
        assertThat(moved.getStatusCode()).as("move: %s", moved.getBody()).isEqualTo(HttpStatus.OK);
        assertThat((Map<String, Object>) review(acme.adminToken(), appId).get("candidate"))
                .containsEntry("name", "Kasun Perera")
                .containsEntry("email", "kasun.blind@mail.test")
                .containsEntry("phone", "+94 77 123 4567")
                .containsEntry("location", "Colombo");
        assertThat((Map<String, Object>) listApplications(acme.adminToken(), jobId, "").get(0).get("applicant"))
                .containsEntry("name", "Kasun Perera")
                .containsEntry("email", "kasun.blind@mail.test");
        assertThat(applicantsPage(acme.adminToken(), jobId).get(0))
                .containsEntry("candidateName", "Kasun Perera")
                .containsEntry("email", "kasun.blind@mail.test");
    }

    @Test
    void pendingCvBackfill_extractsWithoutWaitingForUploadWorker_andRespectsAuthBoundaries() {
        Workspace acme = newWorkspace("Acme");
        Workspace globex = newWorkspace("Globex");
        Member interviewer = newMemberWithRole(acme, roleId(acme, "Interviewer"));
        Map<String, Object> aiBody = completeVacancy("Async Backfill Role");
        aiBody.put("status", "PUBLISHED");
        aiBody.put("aiScreeningEnabled", true);
        Object aiJobId = create(acme.adminToken(), aiBody).get("id");

        CountDownLatch uploadWorkerEntered = new CountDownLatch(1);
        CountDownLatch releaseUploadWorker = new CountDownLatch(1);
        AtomicInteger extractAttempt = new AtomicInteger();
        extractor.answers(bytes -> {
            if (extractAttempt.getAndIncrement() == 0) {
                uploadWorkerEntered.countDown();
                waitFor(releaseUploadWorker);
            }
            return new ExtractedCvResult(LONG_CV_TEXT, LONG_CV_TEXT.length(), 1, false);
        });

        String candidate = registerCandidateWithoutCv("Dev User", "dev@mail.test");
        uploadCv(candidate, "dev-cv.pdf");
        waitFor(uploadWorkerEntered);

        try {
            // CV row is still PENDING in DB; screening backfills extraction off-TX.
            String appId = apply(candidate, aiJobId);
            await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
                Map<String, Object> row = listApplications(acme.adminToken(), aiJobId, "").get(0);
                assertThat((Map<String, Object>) row.get("screening")).containsEntry("status", "SCORED");
            });
            assertThat(extractor.transactionsSeen()).containsOnly(false);

            // Cross-tenant & non-team interviewer get 404; team interviewer gets 200 GET / 403 rescore.
            assertThat(status(HttpMethod.GET, "/api/v1/jobs/" + aiJobId + "/applications", globex.adminToken()))
                    .isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(status(HttpMethod.GET, "/api/v1/jobs/" + aiJobId + "/applications", interviewer.token()))
                    .isEqualTo(HttpStatus.NOT_FOUND);
            setTeam(acme.adminToken(), aiJobId, interviewer.id());
            assertThat(status(HttpMethod.GET, "/api/v1/jobs/" + aiJobId + "/applications", interviewer.token()))
                    .isEqualTo(HttpStatus.OK);
            assertThat(status(HttpMethod.POST, "/api/v1/applications/" + appId + "/rescore", interviewer.token()))
                    .isEqualTo(HttpStatus.FORBIDDEN);

            // Manual rescore with bypassCache=true; withdrawn refuses rescore (422).
            ResponseEntity<Map<String, Object>> rescore = call(
                    HttpMethod.POST, "/api/v1/applications/" + appId + "/rescore", acme.adminToken(), null);
            assertThat(rescore.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
            assertThat(rescore.getBody()).containsEntry("screeningStatus", "PENDING");
            await().atMost(Duration.ofSeconds(8)).until(() -> aiClient.requests().size() >= 2);
            assertThat(aiClient.requests().get(1).bypassCache()).isTrue();

            call(HttpMethod.DELETE, "/api/v1/applications/" + appId, candidate, null);
            assertThat(status(HttpMethod.POST, "/api/v1/applications/" + appId + "/rescore", acme.adminToken()))
                    .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        } finally {
            releaseUploadWorker.countDown();
        }
    }

    @Test
    void autoScreeningDisabled_leavesUnscreened_andAllowsManualRescoreOnDemand() {
        Workspace acme = newWorkspace("Acme");
        Map<String, Object> manualBody = completeVacancy("Manual Screen Role");
        manualBody.put("status", "PUBLISHED");
        manualBody.put("aiScreeningEnabled", false);
        Object jobId = create(acme.adminToken(), manualBody).get("id");

        String candidate = registerCandidateWithCv("Manual User", "manual@mail.test", "manual-cv");
        String appId = apply(candidate, jobId);

        Map<String, Object> initial = listApplications(acme.adminToken(), jobId, "").get(0);
        assertThat(((Map<String, Object>) initial.get("screening")).get("status")).isNull();
        assertThat(aiClient.requests()).isEmpty();

        ResponseEntity<Map<String, Object>> rescore = call(
                HttpMethod.POST, "/api/v1/applications/" + appId + "/rescore", acme.adminToken(), null);
        assertThat(rescore.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);

        await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
            Map<String, Object> refreshed = listApplications(acme.adminToken(), jobId, "").get(0);
            assertThat((Map<String, Object>) refreshed.get("screening")).containsEntry("status", "SCORED");
        });
    }

    @Test
    void aScoreBelowTheManualThreshold_rejects_andEmailsTheCandidate_whoCanNoLongerWithdraw() {
        Workspace acme = newWorkspace("Acme");
        Object jobId = createScreened(acme, "Rejecting Role", false);
        String candidate = registerCandidateWithCv("Low Scorer", "low@mail.test", "low-cv");
        aiClient.answers(req -> scoreResponse(20, false));

        String appId = apply(candidate, jobId);

        await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> assertThat(emailCapture.messages())
                .filteredOn(mail -> mail.to().equals("low@mail.test")).singleElement()
                .satisfies(mail -> assertThat(mail.html()).contains("Rejecting Role").contains("/applications")));
        assertThat(call(HttpMethod.GET, "/api/v1/applications/" + appId, candidate, null).getBody())
                .containsEntry("status", "REJECTED");
        assertThat(status(HttpMethod.DELETE, "/api/v1/applications/" + appId, candidate))
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    /** The switch can also be the company's own, with the vacancy's left off (BR-9). */
    @Test
    void companyWideBlindMode_hidesTheCandidateOnEveryReviewScreen() {
        Workspace acme = newWorkspace("Acme");
        assertThat(call(HttpMethod.PATCH, "/api/v1/tenant/settings", acme.adminToken(),
                Map.of("blindScreeningEnabled", true)).getStatusCode()).isEqualTo(HttpStatus.OK);
        Object jobId = createScreened(acme, "Blind Role", false);
        String appId = apply(registerCandidateWithCv("Kasun Perera", "kasun.co@mail.test", "Kasun-Perera"), jobId);
        await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> assertThat(
                (Map<String, Object>) listApplications(acme.adminToken(), jobId, "").get(0).get("screening"))
                .containsEntry("status", "SCORED"));

        for (String path : List.of("/api/v1/applications/" + appId + "/review",
                "/api/v1/jobs/" + jobId + "/applicants", "/api/v1/jobs/" + jobId + "/applications")) {
            ResponseEntity<Map<String, Object>> screen = call(HttpMethod.GET, path, acme.adminToken(), null);
            assertThat(screen.getStatusCode()).as(path).isEqualTo(HttpStatus.OK);
            assertThat(String.valueOf(screen.getBody())).as(path)
                    .doesNotContainIgnoringCase("Kasun").doesNotContainIgnoringCase("Moratuwa");
        }
        assertThat(String.valueOf(call(HttpMethod.GET, "/api/v1/applications/" + appId + "/review",
                acme.adminToken(), null).getBody())).contains("Seven years building Java");
        assertThat(status(HttpMethod.GET, "/api/v1/applications/" + appId + "/cv", acme.adminToken()))
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    /** What a restart leaves behind: an application still waiting, with nobody working on it. */
    @Test
    void aLostScreening_isPickedUpAgain_butAFreshOneIsLeftToItsWorker() {
        Workspace acme = newWorkspace("Acme");
        Object jobId = createScreened(acme, "Recovered Role", false);
        String appId = apply(registerCandidateWithCv("Lost User", "lost@mail.test", "lost-cv"), jobId);
        await().atMost(Duration.ofSeconds(8)).until(() -> reviewStatus(appId).equals("AUTO_ADVANCED"));
        jdbc.update("DELETE FROM application_scores WHERE application_id = ?::uuid", appId);
        jdbc.update("UPDATE applications SET review_status = 'PENDING_SCREENING', status = 'APPLIED', "
                + "updated_at = now() WHERE id = ?::uuid", appId);

        recovery.recover();
        assertThat(reviewStatus(appId)).isEqualTo("PENDING_SCREENING");

        jdbc.update("UPDATE applications SET updated_at = now() - interval '1 hour' WHERE id = ?::uuid", appId);
        recovery.recover();
        assertThat(reviewStatus(appId)).isEqualTo("AUTO_ADVANCED");
        assertThat(aiClient.requests()).hasSize(2);
    }

    // ------------------------------------------------------------------ helpers

    private Object createScreened(Workspace workspace, String title, boolean blindMode) {
        Map<String, Object> body = completeVacancy(title);
        body.put("status", "PUBLISHED");
        body.put("aiScreeningEnabled", true);
        body.put("pipelineTemplateId", createTemplate(workspace, false, blindMode));
        return create(workspace.adminToken(), body).get("id");
    }

    private String reviewStatus(String applicationId) {
        return jdbc.queryForObject("SELECT review_status FROM applications WHERE id = ?::uuid",
                String.class, applicationId);
    }

    private Object createTemplate(Workspace acme, boolean idealMatching, boolean blindMode) {
        return call(HttpMethod.POST, "/api/v1/pipeline-templates", acme.adminToken(), Map.of(
                "name", "Template-" + UUID.randomUUID().toString().substring(0, 6),
                "description", "Pipeline",
                "defaultAutoThreshold", 80,
                "defaultManualThreshold", 60,
                "idealMatchingEnabled", idealMatching,
                "blindModeEnabled", blindMode,
                "stages", List.of(
                        Map.of("position", 0, "stageType", "POST_APPLICATION", "name", "Applied"),
                        Map.of("position", 1, "stageType", "INTERVIEW", "name", "Panel", "benchmark", 70),
                        Map.of("position", 2, "stageType", "ONBOARD", "name", "Offer"))))
                .getBody().get("id");
    }

    private String registerCandidateWithCv(String fullName, String email, String marker) {
        String token = registerCandidateWithoutCv(fullName, email);
        uploadCv(token, marker + ".pdf");
        extractor.awaitMinCalls(1);
        return token;
    }

    private String registerCandidateWithoutCv(String fullName, String email) {
        call(HttpMethod.POST, "/api/v1/public/candidates/register", null, Map.of(
                "fullName", fullName,
                "identityCardNumber", "200012345678",
                "address", "Colombo",
                "contactNumber", "+94 77 123 4567",
                "email", email,
                "password", PASSWORD));
        rest.postForEntity("/api/v1/auth/verify-email",
                json(Map.of("token", tokenIn(emailCapture.lastVerificationLink())), null), String.class);
        emailCapture.clear();
        return (String) loginResponse(null, email, PASSWORD).getBody().get("accessToken");
    }

    private void uploadCv(String token, String filename) {
        HttpHeaders pdf = new HttpHeaders();
        pdf.setContentType(MediaType.APPLICATION_PDF);
        Map<String, Object> me = call(HttpMethod.GET, "/api/v1/candidates/me", token, null).getBody();
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("fullName", me.get("fullName"));
        form.add("email", me.get("email"));
        form.add("identityCardNumber", "200012345678");
        form.add("phone", "+94 77 123 4567");
        form.add("addToTalentPool", "true");
        byte[] bytes = ("%PDF-1.4 " + filename).getBytes(StandardCharsets.UTF_8);
        form.add("cv", new HttpEntity<>(new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return filename;
            }
        }, pdf));
        HttpHeaders headers = bearer(token);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        assertThat(rest.exchange("/api/v1/candidates/me", HttpMethod.PUT, new HttpEntity<>(form, headers), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private String apply(String candidateToken, Object jobId) {
        ResponseEntity<Map<String, Object>> response =
                call(HttpMethod.POST, "/api/v1/applications/jobs/" + jobId, candidateToken, null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return (String) response.getBody().get("id");
    }

    private List<Map<String, Object>> listApplications(String token, Object jobId, String query) {
        String path = "/api/v1/jobs/" + jobId + "/applications" + (query.isEmpty() ? "" : "?" + query);
        ResponseEntity<Map<String, Object>> response = call(HttpMethod.GET, path, token, null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (List<Map<String, Object>>) response.getBody().get("content");
    }

    private Map<String, Object> review(String token, String applicationId) {
        ResponseEntity<Map<String, Object>> response = call(HttpMethod.GET,
                "/api/v1/applications/" + applicationId + "/review", token, null);
        assertThat(response.getStatusCode()).as("review: %s", response.getBody()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private static Map<String, Object> screeningHistory(Map<String, Object> review) {
        List<Map<String, Object>> history = (List<Map<String, Object>>) review.get("history");
        return history.stream().filter(line -> "AI_SCREENED".equals(line.get("type"))).findFirst().orElseThrow();
    }

    private static void assertMaskedReview(Map<String, Object> review) {
        Map<String, Object> candidate = (Map<String, Object>) review.get("candidate");
        assertThat((String) candidate.get("name")).startsWith("Applicant #");
        assertThat(candidate.get("email")).isNull();
        assertThat(candidate.get("phone")).isNull();
        assertThat(candidate.get("location")).isNull();
    }

    private static void assertMaskedScreeningRow(Map<String, Object> row) {
        Map<String, Object> applicant = (Map<String, Object>) row.get("applicant");
        Map<String, Object> screening = (Map<String, Object>) row.get("screening");
        assertThat((String) applicant.get("name")).startsWith("Anonymous Applicant #");
        assertThat(applicant.get("email")).isNull();
        assertThat((String) screening.get("summary"))
                .doesNotContain("University of Moratuwa")
                .doesNotContain("Kasun Perera")
                .contains("BSc in Computer Science");
    }

    private static void assertMaskedApplicantRow(Map<String, Object> row) {
        assertThat((String) row.get("candidateName")).startsWith("Applicant #");
        assertThat(row.get("email")).isNull();
    }

    private List<Map<String, Object>> applicantsPage(String token, Object jobId) {
        ResponseEntity<Map<String, Object>> response = call(HttpMethod.GET,
                "/api/v1/jobs/" + jobId + "/applicants", token, null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (List<Map<String, Object>>) response.getBody().get("content");
    }

    private static Object stageOf(List<Map<String, Object>> stages, String type) {
        return stages.stream().filter(stage -> type.equals(stage.get("stageType")))
                .findFirst().orElseThrow().get("id");
    }

    private long applicationVersion(String applicationId) {
        Long version = jdbc.queryForObject("SELECT version FROM applications WHERE id = ?::uuid",
                Long.class, applicationId);
        return version == null ? 0L : version;
    }

    private static AiScreeningResponse scoreResponse(int overallScore, boolean cached) {
        return new AiScreeningResponse(
                overallScore,
                "Kasun Perera holds a BSc in Computer Science from University of Moratuwa.",
                List.of("Strong Java"),
                List.of("Limited Go"),
                List.of(new CriterionScore("Java", overallScore, "Experienced Java developer")),
                "gemini-2.5-flash",
                "v1",
                cached);
    }

    private ResponseEntity<Map<String, Object>> setTeam(String token, Object vacancyId, UUID... members) {
        return call(HttpMethod.PUT, "/api/v1/jobs/" + vacancyId + "/hiring-team", token,
                Map.of("memberIds", List.of(members).stream().map(UUID::toString).toList()));
    }

    private HttpStatus status(HttpMethod method, String path, String token) {
        return HttpStatus.valueOf(call(method, path, token, null).getStatusCode().value());
    }

    private static void waitFor(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    @TestConfiguration
    static class MockAiConfig {

        @Bean
        @Primary
        FakeExtractor fakeCvExtractor() {
            return new FakeExtractor();
        }

        @Bean
        @Primary
        FakeAiClient fakeAiClient() {
            return new FakeAiClient();
        }

        static class FakeExtractor implements CvTextExtractor {
            private final AtomicInteger calls = new AtomicInteger();
            private final List<Boolean> transactions = new CopyOnWriteArrayList<>();
            private volatile Function<byte[], ExtractedCvResult> behavior;

            void reset() {
                calls.set(0);
                transactions.clear();
                behavior = bytes -> new ExtractedCvResult(LONG_CV_TEXT, LONG_CV_TEXT.length(), 1, false);
            }

            void answers(Function<byte[], ExtractedCvResult> behavior) {
                this.behavior = behavior;
            }

            void awaitMinCalls(int minCalls) {
                await().atMost(Duration.ofSeconds(5)).until(() -> calls.get() >= minCalls);
            }

            List<Boolean> transactionsSeen() {
                return List.copyOf(transactions);
            }

            @Override
            public ExtractedCvResult extract(byte[] fileBytes, String filename, String mimeType) {
                transactions.add(TransactionSynchronizationManager.isActualTransactionActive());
                calls.incrementAndGet();
                return behavior.apply(fileBytes);
            }
        }

        static class FakeAiClient implements AiScreeningClient {
            private final List<AiScreeningRequest> requests = new CopyOnWriteArrayList<>();
            private final List<Boolean> transactions = new CopyOnWriteArrayList<>();
            private volatile Function<AiScreeningRequest, AiScreeningResponse> responder;

            void reset() {
                requests.clear();
                transactions.clear();
                responder = req -> scoreResponse(85, false);
            }

            void answers(Function<AiScreeningRequest, AiScreeningResponse> responder) {
                this.responder = responder;
            }

            List<AiScreeningRequest> requests() {
                return List.copyOf(requests);
            }

            List<Boolean> transactionsSeen() {
                return List.copyOf(transactions);
            }

            @Override
            public AiScreeningResponse screen(AiScreeningRequest request) {
                transactions.add(TransactionSynchronizationManager.isActualTransactionActive());
                requests.add(request);
                return responder.apply(request);
            }
        }
    }
}

package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.talentpipe.matching.scoring.ApplicationMatchScoreRepository;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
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
 * MRP-405: the live pipeline board and safe stage moves against real
 * PostgreSQL — stage columns with counts and scorecards, live pgvector scores
 * and days in stage, blind labels hidden until Onboard, scorecard-blocked
 * moves, stale versions, ended applications, permissions and tenant isolation,
 * and stage history origins (System / Automatic / Manual).
 */
class PipelineBoardIntegrationTest extends AbstractJobIntegrationTest {

    private static final String MODEL = "gemini-embedding-001";
    private static final int DIMS = 768;

    @TempDir
    static Path uploads;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("talentpipe.storage.upload-dir", () -> uploads.toString());
    }

    @Autowired
    private ApplicationMatchScoreRepository matchScores;

    private Workspace company;

    @BeforeEach
    void setUp() {
        company = newWorkspace("Acme Labs");
    }

    @Test
    void boardShowsEveryStageWithCandidatesScoresAndDaysInStage_andBlindHidesNamesUntilOnboard() {
        Object jobId = vacancy("Backend Engineer", true, true);
        Candidate candidate = register("Kasun Perera", true);
        Object applicationId = apply(candidate, jobId);
        seedVectorScore(jobId, applicationId, 80);

        Map<String, Object> initialBoard = board(company.adminToken(), jobId, "?includeInactive=true");
        List<Map<String, Object>> stages = list(initialBoard, "stages");
        assertThat(stages).extracting(stage -> stage.get("type"))
                .containsExactly("POST_APPLICATION", "SCREENING", "INTERVIEW", "ONBOARD");
        Map<String, Object> screeningStage = stage(stages, "SCREENING");
        Map<String, Object> interviewStage = stage(stages, "INTERVIEW");
        Map<String, Object> onboardStage = stage(stages, "ONBOARD");
        simulateHeldAutoAdvance(applicationId, (String) screeningStage.get("id"));

        Map<String, Object> board = board(company.adminToken(), jobId, "?includeInactive=true");
        List<Map<String, Object>> refreshedStages = list(board, "stages");
        long version = assertHeldBoard(board, jobId, applicationId,
                stage(refreshedStages, "SCREENING"), stage(refreshedStages, "INTERVIEW"));

        // Define the interview scorecard; the board now marks the round ready.
        saveScorecard(company.adminToken(), jobId, (String) interviewStage.get("id"));
        assertThat(stage(list(board(company.adminToken(), jobId, "?includeInactive=true"), "stages"), "INTERVIEW"))
                .containsEntry("scorecardDefined", true);

        // Move the held AUTO_ADVANCED applicant to Onboard: the recruiter decision is recorded and blind reveals the name.
        ResponseEntity<Map<String, Object>> moved = call(HttpMethod.PATCH,
                "/api/v1/applications/" + applicationId + "/stage", company.adminToken(),
                Map.of("stageId", onboardStage.get("id"), "version", version));
        assertThat(moved.getStatusCode()).as("move: %s", moved.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(moved.getBody()).containsEntry("currentStageId", onboardStage.get("id"));
        Map<String, Object> movedApplication = map(moved.getBody(), "application");
        assertThat(movedApplication).containsEntry("reviewStatus", "ADVANCED_BY_RECRUITER")
                .containsEntry("status", "SHORTLISTED");
        assertThat(movedApplication.get("decidedAt")).isNotNull();

        Map<String, Object> after = board(company.adminToken(), jobId, "?includeInactive=true");
        assertThat(list(after, "cards")).singleElement()
                .satisfies(shown -> assertThat(shown).containsEntry("candidateName", "Kasun Perera"));

        // History: chronological, each line classified System / Automatic / Manual, with the scorecard hold flag.
        ResponseEntity<List<Map<String, Object>>> historyResponse =
                callForList("/api/v1/applications/" + applicationId + "/history", company.adminToken());
        assertThat(historyResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> history = historyResponse.getBody();
        assertThat(history).extracting(line -> line.get("type"))
                .containsExactly("SUBMITTED", "AI_SCREENED", "STAGE_CHANGED");
        assertThat(history).extracting(line -> line.get("origin"))
                .containsExactly("SYSTEM", "AUTOMATIC", "MANUAL");
        assertThat(history.get(1)).containsEntry("heldForScorecard", true);
        assertThat(history.get(2)).containsEntry("actorName", "Ada Lovelace").containsEntry("toStage", "Onboard");
    }

    @Test
    void companyWideBlindSetting_masksBoardMoveReviewAndApplicantsList_whenVacancyBlindIsOff() {
        assertThat(call(HttpMethod.PATCH, "/api/v1/tenant/settings", company.adminToken(),
                Map.of("blindScreeningEnabled", true)).getStatusCode()).isEqualTo(HttpStatus.OK);
        Object jobId = vacancy("Company Blind Role", false, true);
        Candidate candidate = register("Kasun Perera", true);
        Object applicationId = apply(candidate, jobId);
        seedVectorScore(jobId, applicationId, 80);

        Map<String, Object> board = board(company.adminToken(), jobId, "");
        List<Map<String, Object>> stages = list(board, "stages");
        Map<String, Object> card = list(board, "cards").get(0);
        assertThat(board).containsEntry("blind", true);
        assertThat(card).containsEntry("candidateName", "Applicant #1");

        String interviewStageId = (String) stage(stages, "INTERVIEW").get("id");
        saveScorecard(company.adminToken(), jobId, interviewStageId);
        ResponseEntity<Map<String, Object>> movedToInterview = move(company.adminToken(), applicationId,
                interviewStageId, ((Number) card.get("version")).longValue());
        assertThat(movedToInterview.getStatusCode()).as("move: %s", movedToInterview.getBody())
                .isEqualTo(HttpStatus.OK);
        assertMaskedReview(movedToInterview.getBody());

        Map<String, Object> review = review(company.adminToken(), applicationId);
        assertThat(map(review, "application")).containsEntry("status", "SHORTLISTED");
        assertMaskedReview(review);
        assertMaskedApplicant(applicantRows(company.adminToken(), jobId).get(0));

        long interviewVersion = ((Number) map(review, "application").get("version")).longValue();
        ResponseEntity<Map<String, Object>> movedToOnboard = move(company.adminToken(), applicationId,
                (String) stage(stages, "ONBOARD").get("id"), interviewVersion);
        assertThat(movedToOnboard.getStatusCode()).as("move: %s", movedToOnboard.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(map(movedToOnboard.getBody(), "candidate")).containsEntry("name", "Kasun Perera")
                .containsEntry("email", candidate.email());
    }

    @Test
    void movingToInterviewWithoutAScorecardIsBlocked_andStaleOrEndedMovesAreRefused() {
        Object jobId = vacancy("Manual Screen Role", false, false);
        Candidate manual = register("Manual Candidate", false);
        Object manualApplication = apply(manual, jobId);

        Map<String, Object> board = board(company.adminToken(), jobId, "?includeInactive=true");
        List<Map<String, Object>> stages = list(board, "stages");
        String interviewId = (String) stage(stages, "INTERVIEW").get("id");
        String onboardingId = (String) stage(stages, "ONBOARD").get("id");
        String screeningId = (String) stage(stages, "SCREENING").get("id");
        Map<String, Object> card = list(board, "cards").get(0);
        long version = ((Number) card.get("version")).longValue();

        ResponseEntity<Map<String, Object>> blocked = move(company.adminToken(), manualApplication,
                interviewId, version);
        assertThat(blocked.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(blocked.getBody()).containsEntry("code", "SCORECARD_REQUIRED");
        assertThat((Map<String, Object>) blocked.getBody().get("details")).containsEntry("stageId", interviewId);
        assertThat((List<Map<String, Object>>) board(company.adminToken(), jobId, "?includeInactive=true")
                .get("cards")).singleElement().satisfies(unchanged ->
                        assertThat(unchanged).doesNotContainEntry("stageId", interviewId));

        saveScorecard(company.adminToken(), jobId, interviewId);
        ResponseEntity<Map<String, Object>> moved = move(company.adminToken(), manualApplication, interviewId,
                version);
        assertThat(moved.getStatusCode()).as("move: %s", moved.getBody()).isEqualTo(HttpStatus.OK);
        Map<String, Object> application = map(moved.getBody(), "application");
        assertThat(application).containsEntry("reviewStatus", "ADVANCED_BY_RECRUITER")
                .containsEntry("status", "SHORTLISTED");

        // A stale version cannot overwrite the move.
        ResponseEntity<Map<String, Object>> stale = move(company.adminToken(), manualApplication, screeningId,
                version);
        assertThat(stale.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(stale.getBody()).containsEntry("code", "CONCURRENT_UPDATE");

        // A rejected application cannot move and is hidden unless inactive cards are requested.
        ResponseEntity<Map<String, Object>> rejected = call(HttpMethod.PATCH,
                "/api/v1/applications/" + manualApplication + "/status", company.adminToken(),
                Map.of("status", "REJECTED"));
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.OK);
        long rejectedVersion = jdbc.queryForObject("SELECT version FROM applications WHERE id = ?::uuid",
                Long.class, manualApplication);
        ResponseEntity<Map<String, Object>> ended = move(company.adminToken(), manualApplication, onboardingId,
                rejectedVersion);
        assertThat(ended.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(ended.getBody()).containsEntry("code", "BUSINESS_RULE");

        Map<String, Object> defaultBoard = board(company.adminToken(), jobId, "");
        assertThat(list(defaultBoard, "cards")).isEmpty();
        assertThat(defaultBoard).containsEntry("inactiveCount", 1);
        assertThat(list(board(company.adminToken(), jobId, "?includeInactive=true"), "cards")).hasSize(1);
    }

    @Test
    void theBoardAndMovesRespectTeamAccessTenantIsolationAndPermissions() {
        Object jobId = vacancy("Scoped Role", false, false);
        Workspace other = newWorkspace("Globex");
        Member interviewer = newMemberWithRole(company, roleId(company, "Interviewer"));

        assertThat(call(HttpMethod.GET, "/api/v1/jobs/" + jobId + "/board", company.adminToken(), null)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/jobs/" + jobId + "/board", other.adminToken(), null)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/jobs/" + jobId + "/board", interviewer.token(), null)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // Adding the interviewer to the hiring team gives read access, never move permission.
        ResponseEntity<Map<String, Object>> team = call(HttpMethod.PUT, "/api/v1/jobs/" + jobId + "/hiring-team",
                company.adminToken(), Map.of("memberIds", List.of(interviewer.id().toString())));
        assertThat(team.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> board = board(interviewer.token(), jobId, "");
        assertThat(board).containsKey("stages");
        String onboardId = (String) stage(list(board, "stages"), "ONBOARD").get("id");

        Candidate candidate = register("Scoped Candidate", false);
        Object applicationId = apply(candidate, jobId);
        long version = ((Number) list(board(company.adminToken(), jobId, ""), "cards").get(0).get("version")).longValue();

        ResponseEntity<Map<String, Object>> forbidden = move(interviewer.token(), applicationId, onboardId,
                version);
        assertThat(forbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(move(other.adminToken(), applicationId, onboardId, version).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    // ---------------------------------------------------------------- helpers

    private record Candidate(String fullName, String email, String token) {
    }

    private static long assertHeldBoard(Map<String, Object> board, Object jobId, Object applicationId,
                                        Map<String, Object> screeningStage,
                                        Map<String, Object> interviewStage) {
        assertThat(board).containsEntry("jobId", jobId.toString()).containsEntry("blind", true);
        assertThat(map(board, "thresholds")).containsEntry("auto", 80).containsEntry("manual", 70)
                .containsEntry("fromPipeline", true);
        List<Map<String, Object>> cards = list(board, "cards");
        assertThat(cards).hasSize(1);
        Map<String, Object> card = cards.get(0);
        assertThat(card).containsEntry("applicationId", applicationId)
                .containsEntry("candidateName", "Applicant #1")
                .containsEntry("score", 80)
                .containsEntry("scoreStatus", "SCORED")
                .containsEntry("reviewStatus", "AUTO_ADVANCED")
                .containsEntry("stageId", screeningStage.get("id"));
        assertThat(card.get("appliedAt")).isNotNull();
        assertThat(card.get("stageEnteredAt")).isNotNull();
        assertThat(screeningStage).containsEntry("count", 1).containsEntry("scorecardDefined", null);
        assertThat(interviewStage).containsEntry("scorecardDefined", false);
        assertThat(board).containsEntry("inactiveCount", 0);
        return ((Number) card.get("version")).longValue();
    }

    private void seedVectorScore(Object jobId, Object applicationId, int targetScore) {
        UUID jobUuid = UUID.fromString(jobId.toString());
        UUID cvId = jdbc.queryForObject("SELECT cv_id FROM applications WHERE id = ?::uuid", UUID.class, applicationId);
        jdbc.update("""
                INSERT INTO job_embeddings (job_id, tenant_id, embedding, content_hash, model_version)
                VALUES (?, ?, CAST(? AS vector), ?, ?)
                ON CONFLICT (job_id) DO UPDATE SET embedding = EXCLUDED.embedding
                """, jobUuid, company.tenantId(), vectorFor(1.0, 0.0), "a".repeat(64), MODEL);
        double x = 0.75 + (targetScore / 100.0) * (0.91 - 0.75);
        double y = Math.sqrt(Math.max(0.0, 1.0 - x * x));
        jdbc.update("""
                INSERT INTO cv_embeddings (cv_id, embedding, content_hash, model_version)
                VALUES (?, CAST(? AS vector), ?, ?)
                ON CONFLICT (cv_id) DO UPDATE SET embedding = EXCLUDED.embedding
                """, cvId, vectorFor(x, y), "b".repeat(64), MODEL);
        matchScores.recomputeForJob(company.tenantId(), jobUuid);
    }

    private void simulateHeldAutoAdvance(Object applicationId, String screeningStageId) {
        UUID appId = UUID.fromString(applicationId.toString());
        UUID stageId = UUID.fromString(screeningStageId);
        jdbc.update("UPDATE applications SET review_status = 'AUTO_ADVANCED', current_stage_id = ? WHERE id = ?",
                stageId, appId);
        jdbc.update("""
                INSERT INTO application_stage_events
                    (application_id, tenant_id, event_type, to_stage_id, from_review_status, to_review_status, metadata)
                VALUES (?, ?, 'AI_SCREENED', ?, 'PENDING_SCREENING', 'AUTO_ADVANCED',
                        '{"score": 80, "heldForScorecard": true}'::jsonb)
                """, appId, company.tenantId(), stageId);
    }

    private static String vectorFor(double first, double second) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < DIMS; i++) {
            if (i > 0) {
                sb.append(',');
            }
            double value = i == 0 ? first : (i == 1 ? second : 0.0);
            sb.append(String.format(Locale.ROOT, "%.6f", value));
        }
        return sb.append(']').toString();
    }

    private Map<String, Object> review(String token, Object applicationId) {
        ResponseEntity<Map<String, Object>> response = call(HttpMethod.GET,
                "/api/v1/applications/" + applicationId + "/review", token, null);
        assertThat(response.getStatusCode()).as("review: %s", response.getBody()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private List<Map<String, Object>> applicantRows(String token, Object jobId) {
        ResponseEntity<Map<String, Object>> response = call(HttpMethod.GET,
                "/api/v1/jobs/" + jobId + "/applicants", token, null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return list(response.getBody(), "content");
    }

    private static void assertMaskedReview(Map<String, Object> review) {
        Map<String, Object> candidate = map(review, "candidate");
        assertThat((String) candidate.get("name")).startsWith("Applicant #");
        assertThat(candidate.get("email")).isNull();
        assertThat(candidate.get("phone")).isNull();
        assertThat(candidate.get("location")).isNull();
    }

    private static void assertMaskedApplicant(Map<String, Object> row) {
        assertThat((String) row.get("candidateName")).startsWith("Applicant #");
        assertThat(row.get("email")).isNull();
    }

    private Object vacancy(String title, boolean blind, boolean aiScreening) {
        UUID template = UUID.fromString((String) createTemplate(company.adminToken(),
                templateBody("Board " + UUID.randomUUID().toString().substring(0, 6), 80, 70, false,
                        standardStages())).get("id"));
        Map<String, Object> body = completeVacancy(title);
        body.put("status", "PUBLISHED");
        body.put("pipelineTemplateId", template);
        body.put("blindModeEnabled", blind);
        body.put("aiScreeningEnabled", aiScreening);
        return create(company.adminToken(), body).get("id");
    }

    private void saveScorecard(String adminToken, Object jobId, String stageId) {
        ResponseEntity<Map<String, Object>> saved = call(HttpMethod.PUT,
                "/api/v1/jobs/" + jobId + "/stages/" + stageId + "/scorecard", adminToken,
                Map.of("criteria", List.of(Map.of("name", "Technical depth"))));
        assertThat(saved.getStatusCode()).as("scorecard: %s", saved.getBody()).isEqualTo(HttpStatus.OK);
    }

    private Candidate register(String fullName, boolean withCv) {
        String email = fullName.toLowerCase().replaceAll("[^a-z0-9]+", ".") + "-"
                + UUID.randomUUID().toString().substring(0, 6) + "@example.com";
        call(HttpMethod.POST, "/api/v1/public/candidates/register", null, Map.of(
                "fullName", fullName,
                "identityCardNumber", "200012345678",
                "address", "Colombo",
                "contactNumber", "+94 77 123 4567",
                "email", email,
                "password", PASSWORD));
        rest.postForEntity("/api/v1/auth/verify-email",
                json(Map.of("token", tokenIn(emailCapture.lastVerificationLinkFor(email))), null), String.class);
        emailCapture.clear();
        String token = (String) loginResponse(null, email, PASSWORD).getBody().get("accessToken");
        if (withCv) {
            uploadCv(token, fullName, email);
        }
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
        byte[] bytes = ("%PDF-1.4 Kasun Perera holds a BSc in Computer Science and has seven years of Java, "
                + "Spring Boot, Kafka, Docker and PostgreSQL experience.").getBytes(StandardCharsets.UTF_8);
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

    private Object apply(Candidate candidate, Object jobId) {
        ResponseEntity<Map<String, Object>> response = call(HttpMethod.POST,
                "/api/v1/applications/jobs/" + jobId, candidate.token(), null);
        assertThat(response.getStatusCode()).as("apply: %s", response.getBody()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().get("id");
    }

    private Map<String, Object> board(String token, Object jobId, String query) {
        ResponseEntity<Map<String, Object>> response = call(HttpMethod.GET,
                "/api/v1/jobs/" + jobId + "/board" + query, token, null);
        assertThat(response.getStatusCode()).as("board: %s", response.getBody()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private ResponseEntity<Map<String, Object>> move(String token, Object applicationId, String stageId,
                                                     long version) {
        return call(HttpMethod.PATCH, "/api/v1/applications/" + applicationId + "/stage", token,
                Map.of("stageId", stageId, "version", version));
    }

    private static Map<String, Object> stage(List<Map<String, Object>> stages, String type) {
        return stages.stream().filter(stage -> type.equals(stage.get("type"))).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Map<String, Object> value, String key) {
        return (Map<String, Object>) value.get(key);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Map<String, Object> value, String key) {
        return (List<Map<String, Object>>) value.get(key);
    }
}

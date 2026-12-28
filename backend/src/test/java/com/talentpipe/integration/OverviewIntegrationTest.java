package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.talentpipe.matching.scoring.ApplicationMatchScoreRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * The Overview page's figures, through the real API against a real
 * PostgreSQL: they match a sample counted by hand, reach only the vacancies
 * each member may see, and never name an applicant blind mode hides.
 */
@SuppressWarnings("unchecked")
class OverviewIntegrationTest extends AbstractJobIntegrationTest {

    private static final String OVERVIEW = "/api/v1/overview";
    private static final int DIMENSIONS = 768;

    @Autowired
    private ApplicationMatchScoreRepository matchScores;

    private Workspace acme;

    @BeforeEach
    void setUp() {
        acme = newWorkspace("Acme");
    }

    // --------------------------------------------------------------- figures

    @Test
    void theFiguresMatchASampleCountedByHand() {
        Object backend = createPublished(acme.adminToken(), "Backend Engineer").get("id");
        Object frontend = createPublished(acme.adminToken(), "Frontend Engineer").get("id");
        Object closed = createPublished(acme.adminToken(), "Closed Role").get("id");
        create(acme.adminToken(), completeVacancy("Draft Role"));

        // Backend: two waiting (one moved on to screening), one in interview, one rejected.
        apply(candidate("Amara Silva"), backend);
        Object screening = apply(candidate("Bimal Dias"), backend);
        Object interviewing = apply(candidate("Chathu Rao"), backend);
        Object rejected = apply(candidate("Dinuka Alwis"), backend);
        toStage(screening, backend, "SCREENING");
        toStage(interviewing, backend, "INTERVIEW");
        setStatus(rejected, "REJECTED");
        // Frontend: one onboarding, one withdrawn.
        Object onboarding = apply(candidate("Eshan Perera"), frontend);
        toStage(onboarding, frontend, "ONBOARD");
        String leaver = candidate("Fathima Noor");
        Object withdrawn = apply(leaver, frontend);
        assertThat(statusOf(HttpMethod.DELETE, "/api/v1/applications/" + withdrawn, leaver).is2xxSuccessful()).isTrue();
        // A closed role's applicant counts nowhere but the activity.
        apply(candidate("Gayan Mendis"), closed);
        advance(acme.adminToken(), closed, "close");

        Map<String, Object> overview = overview(acme.adminToken());

        assertThat(map(overview, "scope")).containsEntry("allJobs", true).containsEntry("allApplicants", true);
        assertThat(map(overview, "jobs"))
                .containsEntry("open", 2).containsEntry("drafts", 1).containsEntry("total", 4);
        assertThat(map(overview, "applicants"))
                .containsEntry("active", 4).containsEntry("awaitingReview", 2).containsEntry("inInterview", 1)
                .containsEntry("rejected", 1).containsEntry("withdrawn", 1);
        assertThat(stageCounts(overview)).containsExactly(
                "POST_APPLICATION=1", "SCREENING=1", "INTERVIEW=1", "ONBOARD=1");
        // The eight latest events, the closed role's included, newest first.
        List<Map<String, Object>> activity = list(overview, "activity");
        assertThat(activity).hasSize(8);
        assertThat(activity.get(0)).containsEntry("type", "SUBMITTED").containsEntry("origin", "SYSTEM")
                .containsEntry("actorName", null);
        assertThat(person(activity.get(0))).containsEntry("name", "Gayan Mendis")
                .containsEntry("jobTitle", "Closed Role");
        assertThat(activity.get(1)).containsEntry("type", "WITHDRAWN");
        assertThat(activity).filteredOn(line -> "STAGE_CHANGED".equals(line.get("type"))).first()
                .satisfies(line -> assertThat(line).containsEntry("toStage", "Onboard")
                        .containsEntry("actorName", "Ada Lovelace").containsEntry("origin", "MANUAL"));
        assertThat(activity).extracting(line -> (String) line.get("at"))
                .isSortedAccordingTo((a, b) -> Instant.parse(b).compareTo(Instant.parse(a)));
    }

    @Test
    void aNewCompany_getsZerosAndEmptyLists() {
        Map<String, Object> overview = overview(acme.adminToken());

        assertThat(map(overview, "jobs"))
                .containsEntry("open", 0).containsEntry("drafts", 0).containsEntry("total", 0);
        assertThat(map(overview, "applicants").values()).containsOnly(0);
        assertThat(stageCounts(overview)).containsExactly(
                "POST_APPLICATION=0", "SCREENING=0", "INTERVIEW=0", "ONBOARD=0");
        assertThat(list(overview, "topCandidates")).isEmpty();
        assertThat(list(overview, "interviews")).isEmpty();
        assertThat(list(overview, "activity")).isEmpty();
    }

    @Test
    void topCandidates_areTheFiveBestScoresStillWaitingForADecision() {
        Object job = createPublished(acme.adminToken(), "Backend Engineer").get("id");
        int[] scores = {62, 91, 75, 83, 55, 78};
        for (int score : scores) {
            score(job, apply(candidate("Candidate " + score), job), score);
        }
        Object advanced = apply(candidate("Already Advanced"), job);
        score(job, advanced, 99);
        toStage(advanced, job, "INTERVIEW");
        apply(candidate("Not Scored"), job);

        List<Map<String, Object>> top = list(overview(acme.adminToken()), "topCandidates");

        assertThat(top).extracting(row -> row.get("score")).containsExactly(91, 83, 78, 75, 62);
        assertThat(person(top.get(0))).containsEntry("name", "Candidate 91").containsEntry("blind", false);
        assertThat(map(top.get(0), "thresholds")).containsEntry("auto", 80).containsEntry("manual", 70);
    }

    @Test
    void interviews_putTheCallersOwnRoundsFirst_thenTheLongestWaiting() {
        Object first = createPublished(acme.adminToken(), "First Role").get("id");
        Object second = createPublished(acme.adminToken(), "Second Role").get("id");
        Member interviewer = newMemberWithRole(acme, roleId(acme, "Interviewer"));
        jdbc.update("""
                INSERT INTO job_stage_interviewers (job_stage_id, user_id, tenant_id, job_id)
                SELECT id, ?, tenant_id, job_id FROM job_stages WHERE job_id = ?::uuid AND stage_type = 'INTERVIEW'
                """, interviewer.id(), second.toString());
        jdbc.update("DELETE FROM job_stage_interviewers WHERE job_id = ?::uuid AND user_id <> ?",
                second.toString(), interviewer.id());
        Object longest = apply(candidate("Amara Silva"), first);
        Object newest = apply(candidate("Bimal Dias"), first);
        Object theirs = apply(candidate("Chathu Rao"), second);
        toStage(longest, first, "INTERVIEW");
        toStage(newest, first, "INTERVIEW");
        toStage(theirs, second, "INTERVIEW");
        jdbc.update("UPDATE application_stage_events SET created_at = created_at - interval '9 days' "
                + "WHERE application_id = ?::uuid AND event_type = 'STAGE_CHANGED'", longest.toString());

        List<Map<String, Object>> owners = list(overview(acme.adminToken()), "interviews");
        assertThat(owners).extracting(row -> person(row).get("name"))
                .containsExactly("Amara Silva", "Bimal Dias", "Chathu Rao");
        assertThat(owners).extracting(row -> row.get("yours")).containsExactly(true, true, false);
        assertThat(owners.get(0)).containsEntry("stageName", "Technical interview")
                .containsEntry("interviewers", List.of("Ada Lovelace"));
        assertThat(owners.get(2)).containsEntry("interviewers", List.of("Bob Smith"));

        Map<String, Object> interviewers = overview(interviewer.token());
        assertThat(list(interviewers, "interviews")).singleElement().satisfies(row -> {
            assertThat(person(row)).containsEntry("name", "Chathu Rao");
            assertThat(row).containsEntry("yours", true);
        });
    }

    // ------------------------------------------------------------ who sees what

    @Test
    void aMemberWithNeitherPermission_seesOnlyTheVacanciesTheyWorkOn() {
        Object theirs = createPublished(acme.adminToken(), "Their Role").get("id");
        Object other = createPublished(acme.adminToken(), "Other Role").get("id");
        score(theirs, apply(candidate("Amara Silva"), theirs), 80);
        score(other, apply(candidate("Bimal Dias"), other), 90);
        Member interviewer = newMemberWithRole(acme, roleId(acme, "Interviewer"));

        Map<String, Object> before = overview(interviewer.token());
        assertThat(map(before, "scope")).containsEntry("allJobs", false).containsEntry("allApplicants", false);
        assertThat(map(before, "jobs")).containsEntry("total", 0);
        assertThat(map(before, "applicants")).containsEntry("active", 0);
        assertThat(list(before, "activity")).isEmpty();

        assertThat(call(HttpMethod.PUT, "/api/v1/jobs/" + theirs + "/hiring-team", acme.adminToken(),
                Map.of("memberIds", List.of(interviewer.id().toString()))).getStatusCode()).isEqualTo(HttpStatus.OK);

        Map<String, Object> after = overview(interviewer.token());
        assertThat(map(after, "jobs")).containsEntry("open", 1);
        assertThat(map(after, "applicants")).containsEntry("active", 1);
        assertThat(names(after, "topCandidates")).containsExactly("Amara Silva");
        assertThat(names(after, "activity")).containsExactly("Amara Silva");
    }

    @Test
    void jobsAndApplicantsFollowTheirOwnPermission() {
        Object job = createPublished(acme.adminToken(), "Backend Engineer").get("id");
        apply(candidate("Amara Silva"), job);
        Member seesApplicants = newMemberWithRole(acme, customRole("Coordinator", "applications.view.all"));
        Member seesJobs = newMemberWithRole(acme, customRole("Planner", "jobs.view.all"));

        Map<String, Object> coordinator = overview(seesApplicants.token());
        assertThat(map(coordinator, "jobs")).containsEntry("open", 0);
        assertThat(map(coordinator, "applicants")).containsEntry("active", 1);

        Map<String, Object> planner = overview(seesJobs.token());
        assertThat(map(planner, "jobs")).containsEntry("open", 1);
        assertThat(map(planner, "applicants")).containsEntry("active", 0);
        assertThat(list(planner, "activity")).isEmpty();
    }

    @Test
    void anotherCompanyAndACandidate_seeNothingOfIt() {
        Object job = createPublished(acme.adminToken(), "Backend Engineer").get("id");
        String candidate = candidate("Amara Silva");
        score(job, apply(candidate, job), 80);
        Workspace globex = newWorkspace("Globex");

        Map<String, Object> theirs = overview(globex.adminToken());
        assertThat(map(theirs, "jobs")).containsEntry("total", 0);
        assertThat(map(theirs, "applicants")).containsEntry("active", 0);
        assertThat(list(theirs, "topCandidates")).isEmpty();
        assertThat(list(theirs, "activity")).isEmpty();

        assertThat(statusOf(HttpMethod.GET, OVERVIEW, candidate)).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(statusOf(HttpMethod.GET, OVERVIEW, null)).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // ------------------------------------------------------------- blind mode

    @Test
    void aBlindVacancy_hidesNamesInEveryListUntilOnboard() {
        Map<String, Object> body = completeVacancy("Blind Role");
        body.put("status", "PUBLISHED");
        body.put("blindModeEnabled", true);
        assertNamesHiddenUntilOnboard(create(acme.adminToken(), body).get("id"));
    }

    @Test
    void theCompanysBlindSwitch_hidesNamesInEveryListUntilOnboard() {
        assertThat(call(HttpMethod.PATCH, "/api/v1/tenant/settings", acme.adminToken(),
                Map.of("blindScreeningEnabled", true)).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertNamesHiddenUntilOnboard(createPublished(acme.adminToken(), "Ordinary Role").get("id"));
    }

    private void assertNamesHiddenUntilOnboard(Object job) {
        Object interviewing = apply(candidate("Amara Silva"), job);
        Object waiting = apply(candidate("Bimal Dias"), job);
        score(job, waiting, 80);
        toStage(interviewing, job, "INTERVIEW");

        ResponseEntity<String> raw = rest.exchange(OVERVIEW, HttpMethod.GET,
                new HttpEntity<>(bearer(acme.adminToken())), String.class);
        assertThat(raw.getBody()).doesNotContain("Amara", "Silva", "Bimal", "Dias");
        Map<String, Object> hidden = overview(acme.adminToken());
        assertThat(names(hidden, "topCandidates")).containsExactly("Applicant #2");
        assertThat(names(hidden, "interviews")).containsExactly("Applicant #1");
        assertThat(names(hidden, "activity")).containsOnly("Applicant #1", "Applicant #2");
        assertThat(person(list(hidden, "interviews").get(0))).containsEntry("blind", true);

        toStage(interviewing, job, "ONBOARD");
        assertThat(names(overview(acme.adminToken()), "activity")).contains("Amara Silva", "Applicant #2")
                .doesNotContain("Bimal Dias", "Applicant #1");
    }

    // ---------------------------------------------------------------- helpers

    private Map<String, Object> overview(String token) {
        ResponseEntity<Map<String, Object>> response = call(HttpMethod.GET, OVERVIEW, token, null);
        assertThat(response.getStatusCode()).as("overview: %s", response.getBody()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private static List<String> stageCounts(Map<String, Object> overview) {
        return list(overview, "stages").stream().map(stage -> stage.get("type") + "=" + stage.get("count")).toList();
    }

    private static List<Object> names(Map<String, Object> overview, String section) {
        return list(overview, section).stream().map(row -> person(row).get("name")).toList();
    }

    private static Map<String, Object> person(Map<String, Object> row) {
        return map(row, "person");
    }

    private static Map<String, Object> map(Map<String, Object> value, String key) {
        return (Map<String, Object>) value.get(key);
    }

    private static List<Map<String, Object>> list(Map<String, Object> value, String key) {
        return (List<Map<String, Object>>) value.get(key);
    }

    /** Registers and verifies a candidate; returns their access token. */
    private String candidate(String fullName) {
        String email = "c-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        call(HttpMethod.POST, "/api/v1/public/candidates/register", null, Map.of(
                "fullName", fullName, "identityCardNumber", "200012345678", "address", "Colombo",
                "contactNumber", "+94 77 123 4567", "email", email, "password", PASSWORD));
        rest.postForEntity("/api/v1/auth/verify-email",
                json(Map.of("token", tokenIn(emailCapture.lastVerificationLinkFor(email))), null), String.class);
        emailCapture.clear();
        return (String) loginResponse(null, email, PASSWORD).getBody().get("accessToken");
    }

    private Object apply(String candidateToken, Object jobId) {
        ResponseEntity<Map<String, Object>> response =
                call(HttpMethod.POST, "/api/v1/applications/jobs/" + jobId, candidateToken, null);
        assertThat(response.getStatusCode()).as("apply: %s", response.getBody()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().get("id");
    }

    /** Moves an applicant with the API, defining the interview scorecard the first time it is needed. */
    private void toStage(Object applicationId, Object jobId, String type) {
        if (type.equals("INTERVIEW")) {
            defineEveryScorecard(acme.adminToken(), jobId);
        }
        Object stageId = stagesOf(acme.adminToken(), jobId).getBody().stream()
                .filter(stage -> type.equals(stage.get("stageType"))).findFirst().orElseThrow().get("id");
        Long version = jdbc.queryForObject("SELECT version FROM applications WHERE id = ?::uuid", Long.class,
                applicationId.toString());
        ResponseEntity<Map<String, Object>> moved = call(HttpMethod.PATCH,
                "/api/v1/applications/" + applicationId + "/stage", acme.adminToken(),
                Map.of("stageId", stageId, "version", version));
        assertThat(moved.getStatusCode()).as("move: %s", moved.getBody()).isEqualTo(HttpStatus.OK);
    }

    private void setStatus(Object applicationId, String status) {
        assertThat(call(HttpMethod.PATCH, "/api/v1/applications/" + applicationId + "/status", acme.adminToken(),
                Map.of("status", status)).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private UUID customRole(String name, String... permissions) {
        ResponseEntity<Map<String, Object>> created = call(HttpMethod.POST, "/api/v1/roles", acme.adminToken(),
                Map.of("name", name, "description", name, "permissions", new ArrayList<>(List.of(permissions))));
        assertThat(created.getStatusCode()).as("role: %s", created.getBody()).isEqualTo(HttpStatus.CREATED);
        return UUID.fromString((String) created.getBody().get("id"));
    }

    /** Gives the application a CV whose embedding is exactly {@code score} percent similar to the vacancy's. */
    private void score(Object jobId, Object applicationId, int score) {
        UUID cvId = jdbc.queryForObject("""
                INSERT INTO candidate_cvs (candidate_id, file_name, storage_key, mime_type, file_size_bytes,
                                           file_hash_sha256, version, is_active)
                SELECT candidate_id, 'cv.pdf', 'test/' || id, 'application/pdf', 100, ?, 1, false
                FROM applications WHERE id = ?::uuid RETURNING id
                """, UUID.class, "c".repeat(64), applicationId.toString());
        jdbc.update("UPDATE applications SET cv_id = ? WHERE id = ?::uuid", cvId, applicationId.toString());
        jdbc.update("""
                INSERT INTO job_embeddings (job_id, tenant_id, embedding, content_hash, model_version)
                VALUES (?::uuid, ?, CAST(? AS vector), ?, 'test-model') ON CONFLICT (job_id) DO NOTHING
                """, jobId.toString(), acme.tenantId(), vector(1, 0), "a".repeat(64));
        double x = score / 100.0;
        jdbc.update("""
                INSERT INTO cv_embeddings (cv_id, embedding, content_hash, model_version)
                VALUES (?, CAST(? AS vector), ?, 'test-model')
                """, cvId, vector(x, Math.sqrt(1 - x * x)), "b".repeat(64));
        matchScores.recomputeForJob(acme.tenantId(), UUID.fromString(jobId.toString()));
    }

    private static String vector(double first, double second) {
        return String.format(Locale.ROOT, "[%.6f,%.6f", first, second) + ",0".repeat(DIMENSIONS - 2) + "]";
    }
}

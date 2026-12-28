package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * End-to-end tests for interview scorecards (V32, S8-FS1.1), through the real
 * API against a real PostgreSQL: a round takes nobody until its scorecard is
 * defined, only interview rounds may have one, another company sees nothing,
 * and only those who manage vacancies or schedule interviews may change one.
 */
@SuppressWarnings("unchecked")
class InterviewScorecardIntegrationTest extends AbstractJobIntegrationTest {

    private static final String SCORECARD_REQUIRED = "The scorecard for this interview has not been defined yet; "
            + "please define it before advancing candidates to the interview stage.";

    private Workspace acme;
    private Object vacancyId;
    private Object firstRound;

    @BeforeEach
    void aLiveVacancyWhoseRoundsHaveNoScorecards() {
        acme = newWorkspace("Acme");
        vacancyId = createPublished(acme.adminToken(), "Backend Engineer").get("id");
        firstRound = scorecardsOf(acme.adminToken(), vacancyId).getBody().get(0).get("stageId");
    }

    // ---------------------------------------------------------------- the blocker

    @Test
    void aRoundWithoutAScorecard_takesNobody_untilOneIsDefined() {
        Object applicationId = applicantInManualReview();

        ResponseEntity<Map<String, Object>> refused = sendToInterview(applicationId);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(refused.getBody())
                .containsEntry("code", "SCORECARD_REQUIRED")
                .containsEntry("message", SCORECARD_REQUIRED);
        assertThat((Map<String, Object>) refused.getBody().get("details")).containsEntry("stageId", firstRound);
        assertThat(jdbc.queryForObject("SELECT review_status FROM applications WHERE id = ?::uuid", String.class,
                applicationId)).isEqualTo("MANUAL_REVIEW");

        assertThat(saveScorecard(acme.adminToken(), vacancyId, firstRound, "Problem solving").getStatusCode())
                .isEqualTo(HttpStatus.OK);

        ResponseEntity<Map<String, Object>> sent = sendToInterview(applicationId);
        assertThat(sent.getStatusCode()).as("advance: %s", sent.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(sent.getBody()).containsEntry("currentStageId", firstRound);
    }

    @Test
    void theJobPage_seesWhichRoundsAreDefined_andWhichAreMissing() {
        List<Map<String, Object>> before = scorecardsOf(acme.adminToken(), vacancyId).getBody();
        assertThat(before).isNotEmpty().allSatisfy(round -> {
            assertThat(round).containsEntry("defined", false).containsEntry("criterionCount", 0);
        });
        List<Object> interviewStages = stagesOf(acme.adminToken(), vacancyId).getBody().stream()
                .filter(stage -> "INTERVIEW".equals(stage.get("stageType")))
                .map(stage -> stage.get("id"))
                .toList();
        assertThat(before).extracting(round -> round.get("stageId")).containsExactlyElementsOf(interviewStages);

        saveScorecard(acme.adminToken(), vacancyId, firstRound, "Problem solving", "Communication", "Teamwork");

        Map<String, Object> defined = scorecardsOf(acme.adminToken(), vacancyId).getBody().get(0);
        assertThat(defined).containsEntry("defined", true).containsEntry("criterionCount", 3);
    }

    // ---------------------------------------------------------- saving and reading

    @Test
    void aScorecard_isSavedWhole_inOrder_eachCriterionOutOfTen_andCanBeRewritten() {
        ResponseEntity<Map<String, Object>> first =
                saveScorecard(acme.adminToken(), vacancyId, firstRound, " Communication ", "Teamwork");
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getBody()).containsEntry("maxScore", 10);

        // The same name in another case, and the order changed: the old rows go before the new ones arrive.
        ResponseEntity<Map<String, Object>> second =
                saveScorecard(acme.adminToken(), vacancyId, firstRound, "Teamwork", "communication");
        assertThat(second.getStatusCode()).as("rewrite: %s", second.getBody()).isEqualTo(HttpStatus.OK);

        Map<String, Object> read = call(HttpMethod.GET,
                "/api/v1/jobs/" + vacancyId + "/stages/" + firstRound + "/scorecard", acme.adminToken(), null)
                .getBody();
        List<Map<String, Object>> criteria = (List<Map<String, Object>>) read.get("criteria");
        assertThat(criteria).extracting(criterion -> criterion.get("name"))
                .containsExactly("Teamwork", "communication");
        assertThat(criteria).extracting(criterion -> criterion.get("maxScore")).containsOnly(10);
        assertThat(read.get("updatedAt")).isNotNull();
    }

    @Test
    void anEmptyScorecard_tooManyCriteria_orARepeatedName_isRefused() {
        assertThat(saveScorecard(acme.adminToken(), vacancyId, firstRound).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        List<String> many = new ArrayList<>();
        for (int i = 1; i <= 21; i++) {
            many.add("Criterion " + i);
        }
        assertThat(saveScorecard(acme.adminToken(), vacancyId, firstRound, many.toArray(String[]::new))
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ResponseEntity<Map<String, Object>> repeated =
                saveScorecard(acme.adminToken(), vacancyId, firstRound, "Teamwork", "TEAMWORK");
        assertThat(repeated.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(repeated.getBody()).containsEntry("code", "VALIDATION_FAILED");

        assertThat(scorecardsOf(acme.adminToken(), vacancyId).getBody().get(0)).containsEntry("defined", false);
    }

    @Test
    void aStageThatIsNotAnInterview_cannotHaveAScorecard_evenInTheDatabase() {
        Map<String, Object> screening = stagesOf(acme.adminToken(), vacancyId).getBody().stream()
                .filter(stage -> !"INTERVIEW".equals(stage.get("stageType")))
                .findFirst().orElseThrow();

        ResponseEntity<Map<String, Object>> refused =
                saveScorecard(acme.adminToken(), vacancyId, screening.get("id"), "Teamwork");

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(refused.getBody()).containsEntry("message", "Scorecards can only be added to interview stages.");
        Object screeningId = screening.get("id");
        UUID tenantId = acme.tenantId();
        assertThatThrownBy(() -> jdbc.update("INSERT INTO interview_scorecards (tenant_id, job_id, job_stage_id) "
                + "VALUES (?, ?::uuid, ?::uuid)", tenantId, vacancyId, screeningId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void anArchivedVacancy_keepsItsScorecardsAsTheyAre() {
        advance(acme.adminToken(), vacancyId, "close", "archive");

        ResponseEntity<Map<String, Object>> refused =
                saveScorecard(acme.adminToken(), vacancyId, firstRound, "Teamwork");

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    // ----------------------------------------------------------- who may see it

    @Test
    void anotherCompany_getsNotFound_andChangesNothing() {
        saveScorecard(acme.adminToken(), vacancyId, firstRound, "Problem solving");
        Workspace globex = newWorkspace("Globex");

        assertThat(statusOf(HttpMethod.GET, "/api/v1/jobs/" + vacancyId + "/scorecards", globex.adminToken()))
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(statusOf(HttpMethod.GET, "/api/v1/jobs/" + vacancyId + "/stages/" + firstRound + "/scorecard",
                globex.adminToken())).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(saveScorecard(globex.adminToken(), vacancyId, firstRound, "Hijacked").getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);

        assertThat(jdbc.queryForList("SELECT c.name FROM interview_scorecard_criteria c "
                + "JOIN interview_scorecards s ON s.id = c.scorecard_id WHERE s.job_stage_id = ?::uuid",
                String.class, firstRound)).containsExactly("Problem solving");
    }

    @Test
    void anInterviewer_mayNotChangeAScorecard() {
        String interviewer = newMember(acme, "INTERVIEWER");

        assertThat(saveScorecard(interviewer, vacancyId, firstRound, "Teamwork").getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(scorecardsOf(acme.adminToken(), vacancyId).getBody().get(0)).containsEntry("defined", false);
    }

    // ---------------------------------------------------------------- helpers

    private ResponseEntity<Map<String, Object>> sendToInterview(Object applicationId) {
        long version = jdbc.queryForObject("SELECT version FROM applications WHERE id = ?::uuid", Long.class,
                applicationId);
        return call(HttpMethod.POST, "/api/v1/applications/" + applicationId + "/advance-to-interview",
                acme.adminToken(), Map.of("version", version));
    }

    /** A candidate applies; screening is off here, so a recruiter decides, as after a middling score. */
    private Object applicantInManualReview() {
        ResponseEntity<Map<String, Object>> applied =
                call(HttpMethod.POST, "/api/v1/applications/jobs/" + vacancyId, newCandidate(), null);
        assertThat(applied.getStatusCode()).as("apply: %s", applied.getBody()).isEqualTo(HttpStatus.CREATED);
        Object applicationId = applied.getBody().get("id");
        jdbc.update("UPDATE applications SET review_status = 'MANUAL_REVIEW' WHERE id = ?::uuid", applicationId);
        return applicationId;
    }

    /** Registers a candidate, verifies their email and signs them in. */
    private String newCandidate() {
        String email = "nimal-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        call(HttpMethod.POST, "/api/v1/public/candidates/register", null, Map.of(
                "fullName", "Nimal Perera",
                "identityCardNumber", "200012345678",
                "address", "Colombo",
                "contactNumber", "+94 77 123 4567",
                "email", email,
                "password", PASSWORD));
        rest.postForEntity("/api/v1/auth/verify-email",
                json(Map.of("token", tokenIn(emailCapture.lastVerificationLinkFor(email))), null), String.class);
        emailCapture.clear();
        ResponseEntity<Map<String, Object>> login = loginResponse(null, email, PASSWORD);
        assertThat(login.getStatusCode()).as("login: %s", login.getBody()).isEqualTo(HttpStatus.OK);
        return (String) login.getBody().get("accessToken");
    }
}

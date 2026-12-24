package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import com.talentpipe.application.repository.ApplicationStageEventRepository;
import com.talentpipe.application.service.StageScorecards;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * Moving several applicants at once against a real database: all of them or
 * none, one history entry each, and never another company's.
 */
class ApplicantBulkMoveIntegrationTest extends AbstractJobIntegrationTest {

    /** Whether the target round has a scorecard is stubbed so each test focuses on the bulk-move rules; the real lookup is covered by the scorecard tests. */
    @MockitoBean
    private StageScorecards scorecards;

    @MockitoSpyBean
    private ApplicationStageEventRepository events;

    private Workspace company;
    private Object vacancyId;
    private Object interviewId;
    private List<Object> applicants;

    @BeforeEach
    void aVacancyWithThreeApplicants_andAScorecard() {
        when(scorecards.isDefinedFor(any())).thenReturn(true);
        company = newWorkspace("Lumora Labs");
        vacancyId = createPublished(company.adminToken(), "Backend Engineer").get("id");
        interviewId = stagesOf(company.adminToken(), vacancyId).getBody().stream()
                .filter(stage -> "INTERVIEW".equals(stage.get("stageType"))).findFirst().orElseThrow().get("id");
        applicants = List.of(apply("Nimal Perera"), apply("Kamal Silva"), apply("Ann Fernando"));
    }

    @Test
    void everyoneMoves_andTheHistoryCountMatches() {
        ResponseEntity<Map<String, Object>> response = bulkMove(company.adminToken(), applicants);

        assertThat(response.getStatusCode()).as("%s", response.getBody()).isEqualTo(HttpStatus.OK);
        assertThat((List<?>) response.getBody().get("movedIds")).hasSize(3);
        assertThat(inInterview()).isEqualTo(3);
        assertThat(moveEntries()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM applications WHERE status = 'SHORTLISTED' "
                + "AND review_status = 'ADVANCED_BY_RECRUITER' AND decided_by IS NOT NULL", Integer.class)).isEqualTo(3);

        // Sent twice: they are there already, so nothing moves and nothing more is recorded.
        ResponseEntity<Map<String, Object>> again = bulkMove(company.adminToken(), applicants);
        assertThat((List<?>) again.getBody().get("movedIds")).isEmpty();
        assertThat((List<?>) again.getBody().get("alreadyInStageIds")).hasSize(3);
        assertThat(moveEntries()).isEqualTo(3);
    }

    @Test
    void aMissingScorecard_movesNobody() {
        when(scorecards.isDefinedFor(any())).thenReturn(false);

        ResponseEntity<Map<String, Object>> response = bulkMove(company.adminToken(), applicants);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(response.getBody()).containsEntry("code", "SCORECARD_REQUIRED");
        assertNobodyMoved();
    }

    @Test
    void oneWithdrawnOrUnknownApplicant_movesNobody() {
        assertThat(bulkMove(company.adminToken(), List.of(applicants.get(0), UUID.randomUUID())).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        jdbc.update("UPDATE applications SET status = 'WITHDRAWN', review_status = 'WITHDRAWN', withdrawn_at = now() "
                + "WHERE id = ?::uuid", applicants.get(2));
        assertThat(bulkMove(company.adminToken(), applicants).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertNobodyMoved();
    }

    @Test
    void aFailureWhileSavingTheHistory_undoesTheMovesToo() {
        doThrow(new DataIntegrityViolationException("boom")).when(events).saveAll(any());

        assertThat(bulkMove(company.adminToken(), applicants).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertNobodyMoved();
    }

    @Test
    void anotherCompany_getsNotFound_andAnInterviewerMayNotMoveAnyone() {
        assertThat(bulkMove(newWorkspace("Serendib Partners").adminToken(), applicants).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(bulkMove(newMember(company, "INTERVIEWER"), applicants).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertNobodyMoved();
    }

    // ---------------------------------------------------------------- helpers

    private ResponseEntity<Map<String, Object>> bulkMove(String token, List<Object> applicationIds) {
        return call(HttpMethod.POST, "/api/v1/jobs/" + vacancyId + "/applicants/bulk-move", token,
                Map.of("stageId", interviewId, "applicationIds", applicationIds));
    }

    private void assertNobodyMoved() {
        assertThat(inInterview()).isZero();
        assertThat(moveEntries()).isZero();
    }

    private int inInterview() {
        return jdbc.queryForObject("SELECT count(*) FROM applications WHERE current_stage_id = ?::uuid",
                Integer.class, interviewId);
    }

    private int moveEntries() {
        return jdbc.queryForObject("SELECT count(*) FROM application_stage_events WHERE event_type = 'STAGE_CHANGED'",
                Integer.class);
    }

    /** Registers, verifies and signs in a candidate, who then applies. */
    private Object apply(String fullName) {
        String email = fullName.toLowerCase().replace(' ', '.') + "@example.com";
        call(HttpMethod.POST, "/api/v1/public/candidates/register", null, Map.of(
                "fullName", fullName, "identityCardNumber", "200012345678", "address", "Colombo",
                "contactNumber", "+94 77 123 4567", "email", email, "password", PASSWORD));
        rest.postForEntity("/api/v1/auth/verify-email",
                json(Map.of("token", tokenIn(emailCapture.lastVerificationLink())), null), String.class);
        emailCapture.clear();
        String token = (String) loginResponse(null, email, PASSWORD).getBody().get("accessToken");
        ResponseEntity<Map<String, Object>> response =
                call(HttpMethod.POST, "/api/v1/applications/jobs/" + vacancyId, token, null);
        assertThat(response.getStatusCode()).as("apply: %s", response.getBody()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().get("id");
    }
}

package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * Shared plumbing for tests that need interviews: a published vacancy with a
 * chosen panel, candidates who applied or reached the interview round, and
 * the bodies to book an interview and give feedback on it.
 */
abstract class AbstractInterviewIntegrationTest extends AbstractJobIntegrationTest {

    /** Far enough ahead that no interview booked on it has started. */
    protected static final LocalDate DAY = LocalDate.now(ZoneId.of("Asia/Colombo")).plusDays(10);

    protected record Job(Object id, String roundId) {
    }

    protected record CandidateCred(String token, String email, Object applicationId) {
    }

    protected Job publishedJob(Workspace workspace, List<UUID> panel, String title) {
        Map<String, Object> vacancy = createPublished(workspace.adminToken(), title);
        Object jobId = vacancy.get("id");
        List<Map<String, Object>> rounds = panelsOf(workspace.adminToken(), jobId).getBody();
        List<Map<String, Object>> panels = rounds.stream()
                .map(round -> Map.<String, Object>of(
                        "stagePosition", round.get("position"),
                        "interviewerCount", panel.size(),
                        "interviewerIds", panel.stream().map(UUID::toString).toList()))
                .toList();
        HttpHeaders headers = bearer(workspace.adminToken());
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> updated = rest.exchange("/api/v1/jobs/" + jobId + "/interview-panels",
                HttpMethod.PUT, new HttpEntity<>(Map.of("panels", panels), headers),
                String.class);
        assertThat(updated.getStatusCode()).as("panels: %s", updated.getBody()).isEqualTo(HttpStatus.OK);
        String roundId = (String) rounds.get(0).get("stageId");
        defineEveryScorecard(workspace.adminToken(), jobId);
        return new Job(jobId, roundId);
    }

    protected CandidateCred candidateApplied(Workspace workspace, Object jobId, String name) {
        CandidateCred cred = newCandidate(name);
        ResponseEntity<Map<String, Object>> applied =
                call(HttpMethod.POST, "/api/v1/applications/jobs/" + jobId, cred.token(), null);
        assertThat(applied.getStatusCode()).as("apply: %s", applied.getBody()).isEqualTo(HttpStatus.CREATED);
        return new CandidateCred(cred.token(), cred.email(), applied.getBody().get("id"));
    }

    protected CandidateCred candidateAtInterview(Workspace workspace, Object jobId, String name) {
        CandidateCred applied = candidateApplied(workspace, jobId, name);
        jdbc.update("UPDATE applications SET review_status = 'MANUAL_REVIEW' WHERE id = ?::uuid",
                applied.applicationId());
        long version = jdbc.queryForObject("SELECT version FROM applications WHERE id = ?::uuid", Long.class,
                applied.applicationId());
        ResponseEntity<Map<String, Object>> advanced = call(HttpMethod.POST,
                "/api/v1/applications/" + applied.applicationId() + "/advance-to-interview", workspace.adminToken(),
                Map.of("version", version));
        assertThat(advanced.getStatusCode()).as("advance: %s", advanced.getBody()).isEqualTo(HttpStatus.OK);
        return applied;
    }

    protected CandidateCred newCandidate(String name) {
        String email = "cand-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        String nic = String.format("2000%03d%05d", 1 + Math.abs(UUID.randomUUID().hashCode()) % 366,
                Math.abs(UUID.randomUUID().hashCode()) % 100000);
        ResponseEntity<Map<String, Object>> registered = call(HttpMethod.POST,
                "/api/v1/public/candidates/register", null, Map.of(
                        "fullName", name,
                        "identityCardNumber", nic,
                        "address", "Colombo",
                        "contactNumber", "+94 77 123 4567",
                        "email", email,
                        "password", PASSWORD));
        assertThat(registered.getStatusCode()).as("register candidate: %s", registered.getBody())
                .isEqualTo(HttpStatus.CREATED);
        rest.postForEntity("/api/v1/auth/verify-email",
                json(Map.of("token", tokenIn(emailCapture.lastVerificationLinkFor(email))), null), String.class);
        emailCapture.clear();
        ResponseEntity<Map<String, Object>> login = loginResponse(null, email, PASSWORD);
        assertThat(login.getStatusCode()).as("login: %s", login.getBody()).isEqualTo(HttpStatus.OK);
        return new CandidateCred((String) login.getBody().get("accessToken"), email, null);
    }

    protected static Map<String, Object> scheduleBody(Object stageId, LocalDate date, String time, String timeZone,
                                                    String locationType, String location, List<UUID> panel) {
        Map<String, Object> body = new HashMap<>();
        if (stageId != null) {
            body.put("stageId", stageId.toString());
        }
        body.put("date", date.toString());
        body.put("time", time);
        body.put("timeZone", timeZone);
        body.put("durationMinutes", 60);
        body.put("locationType", locationType);
        body.put("location", location);
        body.put("panelUserIds", panel.stream().map(UUID::toString).toList());
        return body;
    }

    protected static Map<String, Object> feedbackBody(UUID criterionA, int scoreA, UUID criterionB, Integer scoreB) {
        List<Map<String, Object>> scores = new ArrayList<>();
        scores.add(Map.of("criterionId", criterionA.toString(), "score", scoreA));
        if (criterionB != null && scoreB != null) {
            scores.add(Map.of("criterionId", criterionB.toString(), "score", scoreB));
        }
        return Map.of("recommendation", "HIRE", "notes", "Solid candidate", "scores", scores);
    }
}

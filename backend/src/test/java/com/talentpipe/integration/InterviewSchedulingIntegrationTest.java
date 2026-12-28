package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * End-to-end tests for S9-FS1.1 / S9-FS2.1: interview scheduling, rescheduling,
 * cancellation, conflict checks, own-interview listings, feedback submission
 * and pass-mark application against real PostgreSQL.
 */
@SuppressWarnings("unchecked")
class InterviewSchedulingIntegrationTest extends AbstractJobIntegrationTest {

    private static final LocalDate DAY = LocalDate.now(ZoneId.of("Asia/Colombo")).plusDays(10);

    // ------------------------------------------------------------- scheduling

    @Test
    void schedulesReschedulesAndCancelsWithHistoryAndTimezoneConversion() {
        Workspace acme = newWorkspace("Acme");
        Member interviewer = newMemberWithRole(acme, roleId(acme, "Interviewer"));
        UUID adminId = UUID.fromString((String) call(HttpMethod.GET, "/api/v1/auth/me", acme.adminToken(), null)
                .getBody().get("id"));
        Job job = publishedJob(acme, List.of(adminId, interviewer.id()), "Backend Engineer");
        CandidateCred candidate = candidateAtInterview(acme, job.id(), "Kasun Perera");

        // A plain interviewer cannot schedule someone else's interview.
        Map<String, Object> scheduleBody = scheduleBody(job.roundId(), DAY, "10:30", "Asia/Colombo",
                "ONLINE", "https://meet.example.com/abc", List.of(adminId, interviewer.id()));
        assertThat(call(HttpMethod.POST, "/api/v1/applications/" + candidate.applicationId() + "/interviews",
                interviewer.token(), scheduleBody).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<Map<String, Object>> scheduled = call(HttpMethod.POST,
                "/api/v1/applications/" + candidate.applicationId() + "/interviews",
                acme.adminToken(), scheduleBody);
        assertThat(scheduled.getStatusCode()).as("schedule: %s", scheduled.getBody())
                .isEqualTo(HttpStatus.CREATED);
        Map<String, Object> created = scheduled.getBody();
        String interviewId = (String) created.get("id");
        assertThat(created).containsEntry("status", "SCHEDULED")
                .containsEntry("roundName", "Technical interview")
                .containsEntry("passMark", 75)
                .containsEntry("timeZone", "Asia/Colombo")
                .containsEntry("locationType", "ONLINE")
                .containsEntry("location", "https://meet.example.com/abc");
        assertThat(created.get("startAt")).isEqualTo(LocalDateTime.of(DAY, LocalTime.of(10, 30))
                .atZone(ZoneId.of("Asia/Colombo")).toInstant().toString());
        assertThat(created.get("endAt")).isEqualTo(LocalDateTime.of(DAY, LocalTime.of(10, 30))
                .atZone(ZoneId.of("Asia/Colombo")).toInstant().plusSeconds(3600).toString());
        assertThat((List<Object>) created.get("panel")).hasSize(2);
        assertThat((List<Map<String, Object>>) created.get("history")).singleElement()
                .satisfies(line -> {
                    assertThat(line).containsEntry("action", "SCHEDULED");
                    assertThat((String) line.get("actorName")).isNotBlank();
                });
        assertThat((Map<String, Object>) created.get("feedbackSummary"))
                .containsEntry("submittedCount", 0).containsEntry("panelCount", 2)
                .containsEntry("complete", false);

        // Interviewer sees only their own booked interview.
        List<Map<String, Object>> mine = callForList("/api/v1/interviews/mine", interviewer.token()).getBody();
        assertThat(mine).singleElement().satisfies(item -> {
            assertThat(item).containsEntry("id", interviewId).containsEntry("candidateName", "Kasun Perera")
                    .containsEntry("feedbackSubmitted", false);
        });

        // Another company gets not found; the candidate sees only their own interview and no feedback fields.
        Workspace globex = newWorkspace("Globex");
        assertThat(statusOf(HttpMethod.GET, "/api/v1/applications/" + candidate.applicationId() + "/interviews",
                globex.adminToken())).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, "/api/v1/applications/" + candidate.applicationId() + "/interviews",
                globex.adminToken(), scheduleBody).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        List<Map<String, Object>> candidateInterviews =
                callForList("/api/v1/candidates/me/interviews", candidate.token()).getBody();
        assertThat(candidateInterviews).singleElement().satisfies(item -> {
            assertThat(item).containsEntry("id", interviewId).containsEntry("status", "SCHEDULED")
                    .containsEntry("jobTitle", "Backend Engineer");
            assertThat(item).doesNotContainKeys("scores", "feedback", "notes", "recommendation", "resultOutcome",
                    "feedbackSummary");
        });
        String otherCandidate = newCandidate("Other Person").token();
        assertThat(callForList("/api/v1/candidates/me/interviews", otherCandidate).getBody()).isEmpty();

        // Reschedule to another day/time zone with a different panel.
        Map<String, Object> moveBody = scheduleBody(null, DAY.plusDays(1), "09:00", "UTC",
                "IN_PERSON", "Colombo office, floor 3", List.of(adminId));
        ResponseEntity<Map<String, Object>> moved = call(HttpMethod.PATCH, "/api/v1/interviews/" + interviewId,
                acme.adminToken(), moveBody);
        assertThat(moved.getStatusCode()).as("reschedule: %s", moved.getBody()).isEqualTo(HttpStatus.OK);
        Map<String, Object> rescheduled = moved.getBody();
        assertThat(rescheduled).containsEntry("status", "RESCHEDULED").containsEntry("timeZone", "UTC")
                .containsEntry("locationType", "IN_PERSON");
        assertThat(rescheduled.get("startAt")).isEqualTo(DAY.plusDays(1).atTime(9, 0).toInstant(ZoneId.of("UTC")
                .getRules().getOffset(DAY.plusDays(1).atTime(9, 0))).toString());
        assertThat((List<Map<String, Object>>) rescheduled.get("history")).hasSize(2);
        Map<String, Object> latestHistory = ((List<Map<String, Object>>) rescheduled.get("history")).get(0);
        assertThat(latestHistory).containsEntry("action", "RESCHEDULED");
        assertThat((Map<String, Object>) latestHistory.get("previousState"))
                .containsEntry("timeZone", "Asia/Colombo");
        assertThat((Map<String, Object>) latestHistory.get("newState")).containsEntry("timeZone", "UTC");

        // Cancel, then cancel again: records one cancellation only.
        ResponseEntity<Map<String, Object>> cancelled = call(HttpMethod.POST,
                "/api/v1/interviews/" + interviewId + "/cancel", acme.adminToken(), null);
        assertThat(cancelled.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(cancelled.getBody()).containsEntry("status", "CANCELLED");
        assertThat(cancelled.getBody().get("cancelledAt")).isNotNull();
        assertThat((List<Map<String, Object>>) cancelled.getBody().get("history")).hasSize(3);
        Map<String, Object> again = call(HttpMethod.POST, "/api/v1/interviews/" + interviewId + "/cancel",
                acme.adminToken(), null).getBody();
        assertThat((List<Map<String, Object>>) again.get("history")).hasSize(3);
    }

    @Test
    void coordinatorWhoSeesEveryApplicant_readsPanelsAndSchedules_butStillCannotSeeTheVacancy() {
        Workspace acme = newWorkspace("Acme");
        Member interviewer = newMemberWithRole(acme, roleId(acme, "Interviewer"));
        Member coordinator = newMemberWithRole(acme, customRole(acme, "Hiring Coordinator",
                "applications.view.all", "interviews.schedule"));
        UUID adminId = UUID.fromString((String) call(HttpMethod.GET, "/api/v1/auth/me", acme.adminToken(), null)
                .getBody().get("id"));
        Job job = publishedJob(acme, List.of(adminId, interviewer.id()), "Backend Engineer");
        CandidateCred candidate = candidateAtInterview(acme, job.id(), "Coordinator Candidate");

        // The applicant screens rely on the panel list to schedule; seeing every applicant includes these panels.
        ResponseEntity<List<Map<String, Object>>> panels = panelsOf(coordinator.token(), job.id());
        assertThat(panels.getStatusCode()).as("panels: %s", panels.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(panels.getBody()).extracting(round -> round.get("name"))
                .containsExactly("Technical interview");
        assertThat((List<Map<String, Object>>) panels.getBody().get(0).get("interviewers"))
                .extracting(person -> person.get("id"))
                .containsExactlyInAnyOrder(adminId.toString(), interviewer.id().toString());

        // It does not widen the vacancy itself: full job reads keep the jobs.view.all rule.
        assertThat(statusOf(HttpMethod.GET, "/api/v1/jobs/" + job.id(), coordinator.token()))
                .isEqualTo(HttpStatus.NOT_FOUND);

        // And the coordinator can book with the configured panel.
        ResponseEntity<Map<String, Object>> scheduled = call(HttpMethod.POST,
                "/api/v1/applications/" + candidate.applicationId() + "/interviews", coordinator.token(),
                scheduleBody(job.roundId(), DAY, "10:30", "Asia/Colombo", "ONLINE",
                        "https://meet.example.com/coordinator", List.of(adminId, interviewer.id())));
        assertThat(scheduled.getStatusCode()).as("schedule: %s", scheduled.getBody())
                .isEqualTo(HttpStatus.CREATED);

        // A plain interviewer outside the vacancy's team still cannot read its panels.
        Member outsider = newMemberWithRole(acme, roleId(acme, "Interviewer"));
        assertThat(statusOf(HttpMethod.GET, "/api/v1/jobs/" + job.id() + "/interview-panels", outsider.token()))
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void blocksBookingOutsideAnInterviewStageAndDoubleBooking() {
        Workspace acme = newWorkspace("Acme");
        Member interviewer = newMemberWithRole(acme, roleId(acme, "Interviewer"));
        UUID adminId = UUID.fromString((String) call(HttpMethod.GET, "/api/v1/auth/me", acme.adminToken(), null)
                .getBody().get("id"));
        Job job = publishedJob(acme, List.of(adminId), "Backend Engineer");

        // Candidate still in screening cannot be booked.
        CandidateCred screening = candidateApplied(acme, job.id(), "Screening Person");
        Map<String, Object> body = scheduleBody(job.roundId(), DAY, "11:00", "Asia/Colombo",
                "ONLINE", "https://meet.example.com/one", List.of(adminId));
        ResponseEntity<Map<String, Object>> outside = call(HttpMethod.POST,
                "/api/v1/applications/" + screening.applicationId() + "/interviews", acme.adminToken(), body);
        assertThat(outside.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat((String) outside.getBody().get("message")).contains("interview stage");

        CandidateCred first = candidateAtInterview(acme, job.id(), "First Person");
        CandidateCred second = candidateAtInterview(acme, job.id(), "Second Person");
        ResponseEntity<Map<String, Object>> firstBooked = call(HttpMethod.POST,
                "/api/v1/applications/" + first.applicationId() + "/interviews", acme.adminToken(), body);
        assertThat(firstBooked.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<Map<String, Object>> clash = call(HttpMethod.POST,
                "/api/v1/applications/" + second.applicationId() + "/interviews", acme.adminToken(), body);
        assertThat(clash.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat((String) clash.getBody().get("message")).contains("already booked");

        // Choosing a non-interview round is refused.
        Object screeningStage = stagesOf(acme.adminToken(), job.id()).getBody().stream()
                .filter(stage -> "SCREENING".equals(stage.get("stageType")))
                .findFirst().orElseThrow().get("id");
        Map<String, Object> wrongRound = new HashMap<>(body);
        wrongRound.put("stageId", screeningStage);
        assertThat(call(HttpMethod.POST, "/api/v1/applications/" + second.applicationId() + "/interviews",
                acme.adminToken(), wrongRound).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // Cancelling frees the interviewer's time.
        String firstId = (String) firstBooked.getBody().get("id");
        call(HttpMethod.POST, "/api/v1/interviews/" + firstId + "/cancel", acme.adminToken(), null);
        assertThat(call(HttpMethod.POST, "/api/v1/applications/" + second.applicationId() + "/interviews",
                acme.adminToken(), body).getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    // --------------------------------------------------------------- feedback

    @Test
    void feedbackIsPanellistsOnlyOnceAndCompleteAverageDrivesPassMark() {
        Workspace acme = newWorkspace("Acme");
        Member ada = newMemberWithRole(acme, roleId(acme, "Interviewer"));
        Member bob = newMemberWithRole(acme, roleId(acme, "Interviewer"));
        UUID adminId = UUID.fromString((String) call(HttpMethod.GET, "/api/v1/auth/me", acme.adminToken(), null)
                .getBody().get("id"));
        Job job = publishedJob(acme, List.of(adminId, ada.id()), "Backend Engineer");
        saveScorecard(acme.adminToken(), job.id(), job.roundId(), "Problem solving", "Communication");
        List<Map<String, Object>> criteria = (List<Map<String, Object>>) call(HttpMethod.GET,
                "/api/v1/jobs/" + job.id() + "/stages/" + job.roundId() + "/scorecard", acme.adminToken(), null)
                .getBody().get("criteria");
        UUID criterionA = UUID.fromString((String) criteria.get(0).get("id"));
        UUID criterionB = UUID.fromString((String) criteria.get(1).get("id"));

        CandidateCred candidate = candidateAtInterview(acme, job.id(), "Nimal Perera");
        ResponseEntity<Map<String, Object>> scheduled = call(HttpMethod.POST,
                "/api/v1/applications/" + candidate.applicationId() + "/interviews", acme.adminToken(),
                scheduleBody(job.roundId(), DAY, "14:00", "Asia/Colombo", "ONLINE",
                        "https://meet.example.com/feedback", List.of(adminId, ada.id())));
        assertThat(scheduled.getStatusCode()).as("schedule: %s", scheduled.getBody())
                .isEqualTo(HttpStatus.CREATED);
        String interviewId = (String) scheduled.getBody().get("id");

        // Missing score, out-of-range score, non-panel member and another company are refused.
        assertThat(call(HttpMethod.POST, "/api/v1/interviews/" + interviewId + "/feedback", acme.adminToken(),
                feedbackBody(criterionA, 8, null, null)).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.POST, "/api/v1/interviews/" + interviewId + "/feedback", acme.adminToken(),
                feedbackBody(criterionA, 11, criterionB, 8)).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.POST, "/api/v1/interviews/" + interviewId + "/feedback", bob.token(),
                feedbackBody(criterionA, 8, criterionB, 8)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        Workspace globex = newWorkspace("Globex");
        assertThat(call(HttpMethod.POST, "/api/v1/interviews/" + interviewId + "/feedback",
                globex.adminToken(), feedbackBody(criterionA, 8, criterionB, 8)).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, "/api/v1/interviews/" + interviewId + "/feedback", candidate.token(),
                feedbackBody(criterionA, 8, criterionB, 8)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // First panellist: feedback saved, average waits for the second panellist.
        ResponseEntity<Map<String, Object>> first = call(HttpMethod.POST,
                "/api/v1/interviews/" + interviewId + "/feedback", acme.adminToken(),
                feedbackBody(criterionA, 8, criterionB, 9));
        assertThat(first.getStatusCode()).as("first feedback: %s", first.getBody()).isEqualTo(HttpStatus.OK);
        assertThat((List<Map<String, Object>>) first.getBody().get("feedback")).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("notes", "Solid candidate")
                        .containsEntry("recommendation", "HIRE"));
        assertThat((Map<String, Object>) first.getBody().get("feedbackSummary"))
                .containsEntry("submittedCount", 1).containsEntry("panelCount", 2)
                .containsEntry("complete", false);
        assertThat(applicationStatus(candidate.applicationId())).isEqualTo("SHORTLISTED");
        assertThat(historyTypes(candidate.applicationId())).doesNotContain("INTERVIEW_RESULT");

        // Sent feedback cannot be sent again.
        assertThat(call(HttpMethod.POST, "/api/v1/interviews/" + interviewId + "/feedback",
                acme.adminToken(), feedbackBody(criterionA, 8, criterionB, 9)).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        // Second panellist: average = (8+9+6+7)/4 = 7.5 -> 75, exactly the benchmark, so it passes.
        ResponseEntity<Map<String, Object>> second = call(HttpMethod.POST,
                "/api/v1/interviews/" + interviewId + "/feedback", ada.token(),
                feedbackBody(criterionA, 6, criterionB, 7));
        assertThat(second.getStatusCode()).as("second feedback: %s", second.getBody()).isEqualTo(HttpStatus.OK);
        Map<String, Object> summary = (Map<String, Object>) second.getBody().get("feedbackSummary");
        assertThat(summary).containsEntry("submittedCount", 2).containsEntry("panelCount", 2)
                .containsEntry("complete", true).containsEntry("outcome", "PASSED");
        assertThat(((Number) summary.get("averageScore")).doubleValue()).isEqualTo(75.0);
        assertThat(applicationStatus(candidate.applicationId())).isEqualTo("SHORTLISTED");
        assertThat(historyTypes(candidate.applicationId())).contains("INTERVIEW_RESULT");
        List<Map<String, Object>> history = callForList("/api/v1/applications/" + candidate.applicationId()
                + "/history", acme.adminToken()).getBody();
        assertThat(history).last().satisfies(line -> {
            assertThat(line).containsEntry("type", "INTERVIEW_RESULT");
            assertThat((String) line.get("reason")).contains("75.00").contains("met");
        });
    }

    @Test
    void belowPassMarkRejectsOnceWithOneEmail_andAtOrAbovePassWaitsForRecruiter() {
        Workspace acme = newWorkspace("Acme");
        UUID adminId = UUID.fromString((String) call(HttpMethod.GET, "/api/v1/auth/me", acme.adminToken(), null)
                .getBody().get("id"));
        Job job = publishedJob(acme, List.of(adminId), "Backend Engineer");
        saveScorecard(acme.adminToken(), job.id(), job.roundId(), "Problem solving", "Communication");
        List<Map<String, Object>> criteria = (List<Map<String, Object>>) call(HttpMethod.GET,
                "/api/v1/jobs/" + job.id() + "/stages/" + job.roundId() + "/scorecard", acme.adminToken(), null)
                .getBody().get("criteria");
        UUID criterionA = UUID.fromString((String) criteria.get(0).get("id"));
        UUID criterionB = UUID.fromString((String) criteria.get(1).get("id"));

        String jobTitle = "Backend Engineer";
        int[][] cases = {{6, 7}, {7, 8}, {8, 9}}; // 65 (below), 75 (at), 85 (above)
        for (int i = 0; i < cases.length; i++) {
            CandidateCred candidate = candidateAtInterview(acme, job.id(), "Candidate " + i);
            emailCapture.clear();
            ResponseEntity<Map<String, Object>> booked = call(HttpMethod.POST,
                    "/api/v1/applications/" + candidate.applicationId() + "/interviews", acme.adminToken(),
                    scheduleBody(job.roundId(), DAY.plusDays(i), "15:00", "Asia/Colombo", "ONLINE",
                            "https://meet.example.com/" + i, List.of(adminId)));
            assertThat(booked.getStatusCode()).as("book: %s", booked.getBody()).isEqualTo(HttpStatus.CREATED);
            String interviewId = (String) booked.getBody().get("id");
            ResponseEntity<Map<String, Object>> submitted = call(HttpMethod.POST,
                    "/api/v1/interviews/" + interviewId + "/feedback", acme.adminToken(),
                    feedbackBody(criterionA, cases[i][0], criterionB, cases[i][1]));
            assertThat(submitted.getStatusCode()).as("feedback: %s", submitted.getBody()).isEqualTo(HttpStatus.OK);
            double expected = (cases[i][0] + cases[i][1]) * 5.0;
            assertThat(((Number) ((Map<String, Object>) submitted.getBody().get("feedbackSummary"))
                    .get("averageScore")).doubleValue()).isEqualTo(expected);

            if (expected < 75) {
                assertThat(((Map<String, Object>) submitted.getBody().get("feedbackSummary")))
                        .containsEntry("outcome", "BELOW_PASS_MARK");
                assertThat(applicationStatus(candidate.applicationId())).isEqualTo("REJECTED");
                assertThat(historyTypes(candidate.applicationId())).contains("INTERVIEW_RESULT");
                await().atMost(Duration.ofSeconds(5)).until(() -> emailCapture.messages().size() == 1);
                assertThat(emailCapture.messages()).singleElement().satisfies(mail -> {
                    assertThat(mail.to()).isEqualTo(candidate.email());
                    assertThat(mail.html()).contains(jobTitle).doesNotContain("65").doesNotContain("score");
                });
            } else {
                assertThat(((Map<String, Object>) submitted.getBody().get("feedbackSummary")))
                        .containsEntry("outcome", "PASSED");
                assertThat(applicationStatus(candidate.applicationId())).isEqualTo("SHORTLISTED");
                assertThat(emailCapture.messages()).isEmpty();
            }
        }
    }

    @Test
    void blindModeMasksCandidateNameOnInterviewerListUntilOnboard() {
        Workspace acme = newWorkspace("Acme");
        Member interviewer = newMemberWithRole(acme, roleId(acme, "Interviewer"));
        UUID adminId = UUID.fromString((String) call(HttpMethod.GET, "/api/v1/auth/me", acme.adminToken(), null)
                .getBody().get("id"));
        assertThat(call(HttpMethod.PATCH, "/api/v1/tenant/settings", acme.adminToken(),
                Map.of("blindScreeningEnabled", true)).getStatusCode()).isEqualTo(HttpStatus.OK);
        Job job = publishedJob(acme, List.of(adminId, interviewer.id()), "Backend Engineer");
        CandidateCred candidate = candidateAtInterview(acme, job.id(), "Secret Candidate");
        assertThat(call(HttpMethod.POST, "/api/v1/applications/" + candidate.applicationId() + "/interviews",
                acme.adminToken(), scheduleBody(job.roundId(), DAY, "16:00", "Asia/Colombo", "ONLINE",
                        "https://meet.example.com/blind", List.of(adminId, interviewer.id()))).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);

        List<Map<String, Object>> mine = callForList("/api/v1/interviews/mine", interviewer.token()).getBody();
        assertThat(mine).singleElement().satisfies(item ->
                assertThat(item).containsEntry("candidateName", "Applicant #1"));
    }

    // ---------------------------------------------------------------- helpers

    private UUID customRole(Workspace workspace, String name, String... permissions) {
        ResponseEntity<Map<String, Object>> role = call(HttpMethod.POST, "/api/v1/roles", workspace.adminToken(),
                Map.of("name", name, "permissions", List.of(permissions)));
        assertThat(role.getStatusCode()).as("role: %s", role.getBody()).isEqualTo(HttpStatus.CREATED);
        return UUID.fromString((String) role.getBody().get("id"));
    }

    private record Job(Object id, String roundId) {
    }

    private record CandidateCred(String token, String email, Object applicationId) {
    }

    private Job publishedJob(Workspace workspace, List<UUID> panel, String title) {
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
                HttpMethod.PUT, new org.springframework.http.HttpEntity<>(Map.of("panels", panels), headers),
                String.class);
        assertThat(updated.getStatusCode()).as("panels: %s", updated.getBody()).isEqualTo(HttpStatus.OK);
        String roundId = (String) rounds.get(0).get("stageId");
        defineEveryScorecard(workspace.adminToken(), jobId);
        return new Job(jobId, roundId);
    }

    private CandidateCred candidateApplied(Workspace workspace, Object jobId, String name) {
        CandidateCred cred = newCandidate(name);
        ResponseEntity<Map<String, Object>> applied =
                call(HttpMethod.POST, "/api/v1/applications/jobs/" + jobId, cred.token(), null);
        assertThat(applied.getStatusCode()).as("apply: %s", applied.getBody()).isEqualTo(HttpStatus.CREATED);
        return new CandidateCred(cred.token(), cred.email(), applied.getBody().get("id"));
    }

    private CandidateCred candidateAtInterview(Workspace workspace, Object jobId, String name) {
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

    private CandidateCred newCandidate(String name) {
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
                json(Map.of("token", tokenIn(emailCapture.lastVerificationLink())), null), String.class);
        emailCapture.clear();
        ResponseEntity<Map<String, Object>> login = loginResponse(null, email, PASSWORD);
        assertThat(login.getStatusCode()).as("login: %s", login.getBody()).isEqualTo(HttpStatus.OK);
        return new CandidateCred((String) login.getBody().get("accessToken"), email, null);
    }

    private static Map<String, Object> scheduleBody(Object stageId, LocalDate date, String time, String timeZone,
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

    private static Map<String, Object> feedbackBody(UUID criterionA, int scoreA, UUID criterionB, Integer scoreB) {
        List<Map<String, Object>> scores = new ArrayList<>();
        scores.add(Map.of("criterionId", criterionA.toString(), "score", scoreA));
        if (criterionB != null && scoreB != null) {
            scores.add(Map.of("criterionId", criterionB.toString(), "score", scoreB));
        }
        return Map.of("recommendation", "HIRE", "notes", "Solid candidate", "scores", scores);
    }

    private String applicationStatus(Object applicationId) {
        return jdbc.queryForObject("SELECT status FROM applications WHERE id = ?::uuid", String.class,
                applicationId);
    }

    private List<String> historyTypes(Object applicationId) {
        return jdbc.queryForList("SELECT event_type FROM application_stage_events WHERE application_id = ?::uuid "
                + "ORDER BY created_at, id", String.class, applicationId);
    }
}

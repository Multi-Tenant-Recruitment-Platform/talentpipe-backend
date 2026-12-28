package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.talentpipe.common.tenant.TenantContext;
import com.talentpipe.notification.inapp.repository.InAppNotificationRepository;
import com.talentpipe.notification.inapp.service.FeedbackOwedNotifier;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * In-app notifications (S9-FS3.1) through the real API against a real
 * PostgreSQL: each event reaches the right people and nobody else, blind
 * hiring holds when they are read, and nobody touches another person's.
 */
@SuppressWarnings("unchecked")
class InAppNotificationIntegrationTest extends AbstractInterviewIntegrationTest {

    private static final String NOTIFICATIONS = "/api/v1/notifications";

    @Autowired
    private FeedbackOwedNotifier feedbackOwed;

    @Autowired
    private InAppNotificationRepository notificationRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private Workspace acme;
    private String owner;
    private UUID ownerId;

    @BeforeEach
    void setUp() {
        acme = newWorkspace("Acme");
        owner = acme.adminToken();
        ownerId = idOf(owner);
    }

    // ----------------------------------------------------------- applications

    @Test
    void aNewApplication_reachesTheVacancysTeam_andNobodyElse() {
        Member teammate = interviewer();
        Member onPanel = interviewer();
        Member otherRecruiter = newMemberWithRole(acme, roleId(acme, "Recruiter"));
        Job job = publishedJob(acme, List.of(onPanel.id()), "Backend Engineer");
        hiringTeam(job, teammate.id());

        CandidateCred candidate = candidateApplied(acme, job.id(), "Kasun Perera");

        for (String token : List.of(owner, teammate.token())) {
            assertThat(notifications(token)).singleElement().satisfies(line -> assertThat(line)
                    .containsEntry("type", "NEW_APPLICATION")
                    .containsEntry("read", false)
                    .containsEntry("applicationId", candidate.applicationId())
                    .containsEntry("jobId", job.id())
                    .containsEntry("jobTitle", "Backend Engineer")
                    .containsEntry("applicantName", "Kasun Perera")
                    .containsEntry("companyName", null)
                    .containsEntry("interview", null));
            assertThat(unread(token)).isEqualTo(1);
        }
        assertThat(notifications(onPanel.token())).isEmpty();
        assertThat(notifications(otherRecruiter.token())).isEmpty();
        assertThat(notifications(candidate.token())).isEmpty();
    }

    @Test
    void aVacancyWhoseTeamHasLeft_fallsBackToEveryoneWhoSeesAllApplicants() {
        Member recruiter = newMemberWithRole(acme, roleId(acme, "Recruiter"));
        Member interviewer = interviewer();
        Job job = publishedJob(acme, List.of(ownerId), "Backend Engineer");
        jdbc.update("UPDATE job_vacancies SET created_by = NULL, assigned_recruiter_id = NULL, "
                + "hiring_manager_id = NULL WHERE id = ?::uuid", job.id());

        candidateApplied(acme, job.id(), "Kasun Perera");

        assertThat(types(recruiter.token())).containsExactly("NEW_APPLICATION");
        assertThat(types(owner)).containsExactly("NEW_APPLICATION");
        assertThat(types(interviewer.token())).isEmpty();
    }

    @Test
    void theCandidate_isToldOfEachStatusTheySee_andOfNothingElse() {
        Job job = publishedJob(acme, List.of(ownerId), "Backend Engineer");
        CandidateCred candidate = candidateApplied(acme, job.id(), "Kasun Perera");

        setStatus(candidate, "IN_REVIEW");
        setStatus(candidate, "IN_REVIEW");
        setStatus(candidate, "SHORTLISTED");
        // Shortlisted already, so moving on to Onboard changes nothing they see.
        moveToStage(candidate, job, "ONBOARD");
        setStatus(candidate, "REJECTED");

        List<Map<String, Object>> told = notifications(candidate.token());
        assertThat(told).extracting(line -> line.get("type")).containsOnly("APPLICATION_STATUS_CHANGED");
        assertThat(told).extracting(line -> line.get("applicationStatus"))
                .containsExactly("REJECTED", "SHORTLISTED", "IN_REVIEW");
        assertThat(told.get(0)).containsEntry("companyName", "Acme").containsEntry("applicantName", null)
                .containsEntry("applicationId", candidate.applicationId());
        assertThat(types(owner)).containsExactly("NEW_APPLICATION");
    }

    @Test
    void everyWayIntoTheInterviewRound_tellsTheCandidateOnce() {
        Job job = publishedJob(acme, List.of(ownerId), "Backend Engineer");
        CandidateCred sent = candidateAtInterview(acme, job.id(), "Sent Person");
        CandidateCred moved = candidateApplied(acme, job.id(), "Moved Person");
        CandidateCred bulkOne = candidateApplied(acme, job.id(), "Bulk One");
        CandidateCred bulkTwo = candidateApplied(acme, job.id(), "Bulk Two");
        moveToStage(moved, job, "INTERVIEW");
        for (String stage : List.of("INTERVIEW", "ONBOARD")) {
            assertThat(call(HttpMethod.POST, "/api/v1/jobs/" + job.id() + "/applicants/bulk-move", owner,
                    Map.of("stageId", stageId(job, stage), "applicationIds",
                            List.of(bulkOne.applicationId(), bulkTwo.applicationId()))).getStatusCode())
                    .isEqualTo(HttpStatus.OK);
        }

        for (CandidateCred candidate : List.of(sent, moved, bulkOne, bulkTwo)) {
            assertThat(notifications(candidate.token())).singleElement().satisfies(line -> assertThat(line)
                    .containsEntry("type", "APPLICATION_STATUS_CHANGED")
                    .containsEntry("applicationStatus", "SHORTLISTED"));
        }
    }

    @Test
    void aWithdrawal_reachesTheTeam_andTheInterviewersStillToMeetThem() {
        Member upcoming = interviewer();
        Member past = interviewer();
        Job job = publishedJob(acme, List.of(upcoming.id(), past.id()), "Backend Engineer");
        CandidateCred candidate = candidateAtInterview(acme, job.id(), "Kasun Perera");
        end(schedule(job, candidate, "09:00", past.id()));
        schedule(job, candidate, "11:00", upcoming.id());
        readAll(owner, upcoming.token(), past.token(), candidate.token());

        assertThat(statusOf(HttpMethod.DELETE, "/api/v1/applications/" + candidate.applicationId(),
                candidate.token()).is2xxSuccessful()).isTrue();

        assertThat(unreadTypes(owner)).containsExactly("APPLICATION_WITHDRAWN");
        assertThat(unreadTypes(upcoming.token())).containsExactly("APPLICATION_WITHDRAWN");
        assertThat(unreadTypes(past.token())).isEmpty();
        assertThat(unreadTypes(candidate.token())).as("their own doing").isEmpty();
    }

    // ------------------------------------------------------------- interviews

    @Test
    void anInterview_isAnnouncedToItsPanelAndTheCandidate_throughEveryChange() {
        Member stays = interviewer();
        Member leaves = interviewer();
        Member joins = interviewer();
        Job job = publishedJob(acme, List.of(ownerId, stays.id(), leaves.id(), joins.id()), "Backend Engineer");
        CandidateCred candidate = candidateAtInterview(acme, job.id(), "Kasun Perera");
        readAll(owner, candidate.token());

        String interview = schedule(job, candidate, "10:30", ownerId, stays.id(), leaves.id());

        for (String token : List.of(stays.token(), leaves.token())) {
            assertThat(notifications(token)).singleElement().satisfies(line -> {
                assertThat(line).containsEntry("type", "INTERVIEW_SCHEDULED")
                        .containsEntry("applicantName", "Kasun Perera");
                assertThat((Map<String, Object>) line.get("interview")).containsEntry("id", interview)
                        .containsEntry("roundName", "Technical interview")
                        .containsEntry("timeZone", "Asia/Colombo");
            });
        }
        assertThat(unreadTypes(owner)).as("the owner booked it").isEmpty();
        assertThat(unreadTypes(candidate.token())).containsExactly("INTERVIEW_SCHEDULED");
        assertThat(types(joins.token())).isEmpty();
        readAll(stays.token(), leaves.token(), candidate.token());

        ResponseEntity<Map<String, Object>> moved = call(HttpMethod.PATCH, "/api/v1/interviews/" + interview, owner,
                scheduleBody(null, DAY.plusDays(1), "09:00", "UTC", "ONLINE", "https://meet.example.com/new",
                        List.of(stays.id(), joins.id())));
        assertThat(moved.getStatusCode()).as("reschedule: %s", moved.getBody()).isEqualTo(HttpStatus.OK);

        assertThat(unreadTypes(stays.token())).containsExactly("INTERVIEW_RESCHEDULED");
        assertThat(unreadTypes(joins.token())).containsExactly("INTERVIEW_SCHEDULED");
        assertThat(unreadTypes(leaves.token())).containsExactly("INTERVIEW_PANEL_REMOVED");
        assertThat(notifications(leaves.token()).get(0)).containsEntry("applicantName", null);
        assertThat(unreadTypes(candidate.token())).containsExactly("INTERVIEW_RESCHEDULED");
        assertThat((Map<String, Object>) notifications(candidate.token()).get(0).get("interview"))
                .containsEntry("startAt", moved.getBody().get("startAt")).containsEntry("timeZone", "UTC");
        readAll(stays.token(), joins.token(), leaves.token(), candidate.token());

        for (int i = 0; i < 2; i++) {
            call(HttpMethod.POST, "/api/v1/interviews/" + interview + "/cancel", owner, null);
        }
        for (String token : List.of(stays.token(), joins.token(), candidate.token())) {
            assertThat(unreadTypes(token)).containsExactly("INTERVIEW_CANCELLED");
        }
        assertThat(unreadTypes(leaves.token())).isEmpty();
        assertThat(unreadTypes(owner)).isEmpty();
    }

    @Test
    void someoneTakenOffTheRoundAndTheInterview_isStillToldTheyNoLongerHaveIt() {
        Member leaves = interviewer();
        Job job = publishedJob(acme, List.of(ownerId, leaves.id()), "Backend Engineer");
        CandidateCred candidate = candidateAtInterview(acme, job.id(), "Kasun Perera");
        String interview = schedule(job, candidate, "10:30", leaves.id());
        jdbc.update("DELETE FROM job_stage_interviewers WHERE user_id = ?", leaves.id());

        call(HttpMethod.PATCH, "/api/v1/interviews/" + interview, owner, scheduleBody(null, DAY, "12:00",
                "Asia/Colombo", "ONLINE", "https://meet.example.com/new", List.of(ownerId)));

        // They no longer work on the vacancy, so this is all that is left to them.
        assertThat(notifications(leaves.token())).singleElement().satisfies(line -> assertThat(line)
                .containsEntry("type", "INTERVIEW_PANEL_REMOVED").containsEntry("applicantName", null));
        assertThat(unread(leaves.token())).isEqualTo(1);
    }

    // ---------------------------------------------------------- feedback owed

    @Test
    void feedback_isAskedForOnceTheInterviewEnds_andClearedWhenGiven() {
        Member gives = interviewer();
        Member owes = interviewer();
        Job job = publishedJob(acme, List.of(gives.id(), owes.id()), "Backend Engineer");
        CandidateCred candidate = candidateAtInterview(acme, job.id(), "Kasun Perera");
        String interview = schedule(job, candidate, "10:30", gives.id(), owes.id());
        readAll(gives.token(), owes.token(), candidate.token());

        assertThat(feedbackOwed.notifyOwed()).as("it has not happened yet").isZero();
        end(interview);
        assertThat(feedbackOwed.notifyOwed()).isEqualTo(2);
        assertThat(feedbackOwed.notifyOwed()).as("asked already").isZero();
        assertThat(unreadTypes(gives.token())).containsExactly("FEEDBACK_OWED");
        assertThat(unreadTypes(owes.token())).containsExactly("FEEDBACK_OWED");
        assertThat(unreadTypes(candidate.token())).isEmpty();

        giveFeedback(job, interview, gives, 9);

        assertThat(unreadTypes(gives.token())).isEmpty();
        assertThat(unreadTypes(owes.token())).containsExactly("FEEDBACK_OWED");
        assertThat(feedbackOwed.notifyOwed()).isZero();
    }

    @Test
    void feedback_isAskedOnlyOfThoseWhoseRoleMaySubmitIt() {
        Member interviewer = interviewer();
        Member recruiter = newMemberWithRole(acme, roleId(acme, "Recruiter"));
        Job job = publishedJob(acme, List.of(interviewer.id(), recruiter.id(), ownerId), "Backend Engineer");
        CandidateCred candidate = candidateAtInterview(acme, job.id(), "Kasun Perera");
        end(schedule(job, candidate, "10:30", interviewer.id(), recruiter.id(), ownerId));

        assertThat(feedbackOwed.notifyOwed()).isEqualTo(2);

        assertThat(types(interviewer.token())).contains("FEEDBACK_OWED");
        assertThat(types(owner)).contains("FEEDBACK_OWED");
        assertThat(types(recruiter.token())).doesNotContain("FEEDBACK_OWED");
    }

    @Test
    void feedbackBelowThePassMark_tellsTheCandidateTheyWereNotSelected() {
        Member interviewer = interviewer();
        Job job = publishedJob(acme, List.of(interviewer.id()), "Backend Engineer");
        CandidateCred candidate = candidateAtInterview(acme, job.id(), "Kasun Perera");
        String interview = schedule(job, candidate, "10:30", interviewer.id());
        readAll(candidate.token());

        giveFeedback(job, interview, interviewer, 2);

        assertThat(notifications(candidate.token()).get(0)).containsEntry("applicationStatus", "REJECTED");
        assertThat(unread(candidate.token())).isEqualTo(1);
    }

    @Test
    void aRescheduledInterview_owesNothingUntilItEndsAgain() {
        Member interviewer = interviewer();
        Job job = publishedJob(acme, List.of(interviewer.id()), "Backend Engineer");
        CandidateCred candidate = candidateAtInterview(acme, job.id(), "Kasun Perera");
        String interview = schedule(job, candidate, "10:30", interviewer.id());
        end(interview);
        feedbackOwed.notifyOwed();

        call(HttpMethod.PATCH, "/api/v1/interviews/" + interview, owner, scheduleBody(null, DAY, "12:00",
                "Asia/Colombo", "ONLINE", "https://meet.example.com/new", List.of(interviewer.id())));

        assertThat(types(interviewer.token())).doesNotContain("FEEDBACK_OWED");
        end(interview);
        assertThat(feedbackOwed.notifyOwed()).isEqualTo(1);
        assertThat(types(interviewer.token())).startsWith("FEEDBACK_OWED");
    }

    @Test
    void nobodyIsAskedAboutACancelledOldOrEndedCandidacy() {
        Member interviewer = interviewer();
        Job job = publishedJob(acme, List.of(interviewer.id()), "Backend Engineer");
        String cancelled = schedule(job, candidateAtInterview(acme, job.id(), "One"), "09:00", interviewer.id());
        call(HttpMethod.POST, "/api/v1/interviews/" + cancelled + "/cancel", owner, null);
        end(cancelled);
        String old = schedule(job, candidateAtInterview(acme, job.id(), "Two"), "11:00", interviewer.id());
        jdbc.update("UPDATE interviews SET start_at = now() - interval '41 days', end_at = now() - interval '40 days' "
                + "WHERE id = ?::uuid", old);
        CandidateCred rejected = candidateAtInterview(acme, job.id(), "Three");
        String withRejected = schedule(job, rejected, "13:00", interviewer.id());
        setStatus(rejected, "REJECTED");
        end(withRejected);

        assertThat(feedbackOwed.notifyOwed()).isZero();
    }

    @Test
    void anInterviewSomeoneIsChanging_isLeftForTheNextRun() {
        Member interviewer = interviewer();
        Job job = publishedJob(acme, List.of(interviewer.id()), "Backend Engineer");
        String interview = schedule(job, candidateAtInterview(acme, job.id(), "Kasun"), "10:30", interviewer.id());
        end(interview);

        Integer whileLocked = new TransactionTemplate(transactionManager).execute(status -> {
            jdbc.queryForList("SELECT id FROM interviews WHERE id = ?::uuid FOR UPDATE", interview);
            return CompletableFuture.supplyAsync(feedbackOwed::notifyOwed).join();
        });

        assertThat(whileLocked).isZero();
        assertThat(feedbackOwed.notifyOwed()).isEqualTo(1);
    }

    // ------------------------------------------------------------ who sees what

    @Test
    void blindHiring_followsTheRuleAtTheMomentOfReading() {
        Member interviewer = interviewer();
        Job job = publishedJob(acme, List.of(interviewer.id()), "Backend Engineer");
        CandidateCred candidate = candidateAtInterview(acme, job.id(), "Secret Candidate");
        schedule(job, candidate, "10:30", interviewer.id());
        assertThat(applicantNames(owner)).containsExactly("Secret Candidate");

        blindMode(true);
        assertThat(applicantNames(owner)).as("saved before it was switched on").containsExactly("Applicant #1");
        assertThat(applicantNames(interviewer.token())).containsExactly("Applicant #1");
        assertThat(call(HttpMethod.GET, NOTIFICATIONS, owner, null).getBody().toString()).doesNotContain("Secret");

        moveToStage(candidate, job, "ONBOARD");
        assertThat(applicantNames(owner)).containsExactly("Secret Candidate");
    }

    @Test
    void someoneWhoLosesTheVacancy_losesItsNotifications_andTheCountAgrees() {
        Member teammate = interviewer();
        Job job = publishedJob(acme, List.of(ownerId), "Backend Engineer");
        hiringTeam(job, teammate.id());
        candidateApplied(acme, job.id(), "Kasun Perera");
        assertThat(unread(teammate.token())).isEqualTo(1);

        hiringTeam(job);

        assertThat(notifications(teammate.token())).isEmpty();
        assertThat(unread(teammate.token())).isZero();
        assertThat(unread(owner)).isEqualTo(1);
    }

    @Test
    void nobodyReadsOrMarksAnotherPersonsNotifications() {
        Member teammate = interviewer();
        Job job = publishedJob(acme, List.of(ownerId), "Backend Engineer");
        hiringTeam(job, teammate.id());
        CandidateCred candidate = candidateApplied(acme, job.id(), "Kasun Perera");
        setStatus(candidate, "IN_REVIEW");
        String ofOwner = (String) notifications(owner).get(0).get("id");
        String ofCandidate = (String) notifications(candidate.token()).get(0).get("id");
        Workspace globex = newWorkspace("Globex");
        CandidateCred otherCandidate = newCandidate("Other Person");

        for (String stranger : List.of(teammate.token(), globex.adminToken(), candidate.token(),
                otherCandidate.token())) {
            assertThat(markRead(stranger, ofOwner)).isEqualTo(HttpStatus.NOT_FOUND);
        }
        for (String stranger : List.of(owner, globex.adminToken(), otherCandidate.token())) {
            assertThat(markRead(stranger, ofCandidate)).isEqualTo(HttpStatus.NOT_FOUND);
        }
        readAll(globex.adminToken(), otherCandidate.token(), teammate.token());

        assertThat(notifications(globex.adminToken())).isEmpty();
        assertThat(unread(globex.adminToken())).isZero();
        assertThat(notifications(otherCandidate.token())).isEmpty();
        assertThat(unread(owner)).isEqualTo(1);
        assertThat(unread(candidate.token())).isEqualTo(1);
        assertThat(statusOf(HttpMethod.GET, NOTIFICATIONS, null)).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(statusOf(HttpMethod.GET, NOTIFICATIONS + "/unread-count", null))
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void theOrmFilter_scopesNotificationsToTheCompany() {
        Workspace globex = newWorkspace("Globex");
        candidateApplied(acme, publishedJob(acme, List.of(ownerId), "Acme Role").id(), "Kasun Perera");
        candidateApplied(globex, publishedJob(globex, List.of(idOf(globex.adminToken())), "Globex Role").id(),
                "Nimal Silva");

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            TenantContext.set(acme.tenantId());
            try {
                assertThat(notificationRepository.findAll()).singleElement()
                        .satisfies(row -> assertThat(row.getTenantId()).isEqualTo(acme.tenantId()));
            } finally {
                TenantContext.clear();
            }
        });
    }

    // ---------------------------------------------------------------- reading

    @Test
    void readingOneThenAll_bringsTheCountDown_andUnreadOnlyFollows() {
        Job job = publishedJob(acme, List.of(ownerId), "Backend Engineer");
        for (String name : List.of("One", "Two", "Three")) {
            candidateApplied(acme, job.id(), name);
        }
        assertThat(applicantNames(owner)).as("newest first").containsExactly("Three", "Two", "One");
        String newest = (String) notifications(owner).get(0).get("id");

        assertThat(markRead(owner, newest)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(markRead(owner, newest)).as("again").isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(unread(owner)).isEqualTo(2);
        assertThat(notifications(owner).get(0)).containsEntry("read", true);
        Map<String, Object> page = call(HttpMethod.GET, NOTIFICATIONS + "?unreadOnly=true&size=1&page=1", owner, null)
                .getBody();
        assertThat(page).containsEntry("totalElements", 2).containsEntry("totalPages", 2).containsEntry("page", 1)
                .containsEntry("size", 1);
        assertThat((List<Map<String, Object>>) page.get("content")).singleElement()
                .satisfies(line -> assertThat(line).containsEntry("applicantName", "One"));

        readAll(owner);
        assertThat(unread(owner)).isZero();
        assertThat(notifications(owner)).hasSize(3);
        assertThat(call(HttpMethod.GET, NOTIFICATIONS + "?page=-1&size=9999", owner, null).getBody())
                .containsEntry("page", 0).containsEntry("size", 50);
        assertThat(markRead(owner, UUID.randomUUID().toString())).isEqualTo(HttpStatus.NOT_FOUND);
    }

    // ---------------------------------------------------------------- helpers

    private Member interviewer() {
        return newMemberWithRole(acme, roleId(acme, "Interviewer"));
    }

    private UUID idOf(String token) {
        return UUID.fromString((String) call(HttpMethod.GET, "/api/v1/auth/me", token, null).getBody().get("id"));
    }

    private List<Map<String, Object>> notifications(String token) {
        ResponseEntity<Map<String, Object>> answer = call(HttpMethod.GET, NOTIFICATIONS, token, null);
        assertThat(answer.getStatusCode()).as("notifications: %s", answer.getBody()).isEqualTo(HttpStatus.OK);
        return (List<Map<String, Object>>) answer.getBody().get("content");
    }

    private List<Object> types(String token) {
        return notifications(token).stream().map(line -> line.get("type")).toList();
    }

    private List<Object> unreadTypes(String token) {
        List<Object> found = notifications(token).stream().filter(line -> !(Boolean) line.get("read"))
                .map(line -> line.get("type")).toList();
        assertThat(unread(token)).as("the count agrees with the list").isEqualTo(found.size());
        return found;
    }

    private List<Object> applicantNames(String token) {
        return notifications(token).stream().map(line -> line.get("applicantName")).toList();
    }

    private int unread(String token) {
        return (Integer) call(HttpMethod.GET, NOTIFICATIONS + "/unread-count", token, null).getBody().get("count");
    }

    private HttpStatus markRead(String token, String id) {
        return statusOf(HttpMethod.POST, NOTIFICATIONS + "/" + id + "/read", token);
    }

    private void readAll(String... tokens) {
        for (String token : tokens) {
            assertThat(statusOf(HttpMethod.POST, NOTIFICATIONS + "/read-all", token)).isEqualTo(HttpStatus.NO_CONTENT);
        }
    }

    private void hiringTeam(Job job, UUID... memberIds) {
        assertThat(call(HttpMethod.PUT, "/api/v1/jobs/" + job.id() + "/hiring-team", owner,
                Map.of("memberIds", List.of(memberIds))).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private void blindMode(boolean on) {
        assertThat(call(HttpMethod.PATCH, "/api/v1/tenant/settings", owner, Map.of("blindScreeningEnabled", on))
                .getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private void setStatus(CandidateCred candidate, String status) {
        ResponseEntity<Map<String, Object>> answer = call(HttpMethod.PATCH,
                "/api/v1/applications/" + candidate.applicationId() + "/status", owner, Map.of("status", status));
        assertThat(answer.getStatusCode()).as("status: %s", answer.getBody()).isEqualTo(HttpStatus.OK);
    }

    private Object stageId(Job job, String stageType) {
        return stagesOf(owner, job.id()).getBody().stream()
                .filter(stage -> stageType.equals(stage.get("stageType")))
                .findFirst().orElseThrow().get("id");
    }

    private void moveToStage(CandidateCred candidate, Job job, String stageType) {
        Long version = jdbc.queryForObject("SELECT version FROM applications WHERE id = ?::uuid", Long.class,
                candidate.applicationId());
        ResponseEntity<Map<String, Object>> answer = call(HttpMethod.PATCH,
                "/api/v1/applications/" + candidate.applicationId() + "/stage", owner,
                Map.of("stageId", stageId(job, stageType), "version", version));
        assertThat(answer.getStatusCode()).as("stage: %s", answer.getBody()).isEqualTo(HttpStatus.OK);
    }

    private String schedule(Job job, CandidateCred candidate, String time, UUID... panel) {
        ResponseEntity<Map<String, Object>> answer = call(HttpMethod.POST,
                "/api/v1/applications/" + candidate.applicationId() + "/interviews", owner,
                scheduleBody(job.roundId(), DAY, time, "Asia/Colombo", "ONLINE", "https://meet.example.com/a",
                        List.of(panel)));
        assertThat(answer.getStatusCode()).as("schedule: %s", answer.getBody()).isEqualTo(HttpStatus.CREATED);
        return (String) answer.getBody().get("id");
    }

    /** As if the interview had finished an hour ago. */
    private void end(String interviewId) {
        jdbc.update("UPDATE interviews SET start_at = now() - interval '2 hours', end_at = now() - interval '1 hour' "
                + "WHERE id = ?::uuid", interviewId);
    }

    private void giveFeedback(Job job, String interviewId, Member interviewer, int score) {
        List<Map<String, Object>> criteria = (List<Map<String, Object>>) call(HttpMethod.GET,
                "/api/v1/jobs/" + job.id() + "/stages/" + job.roundId() + "/scorecard", owner, null)
                .getBody().get("criteria");
        ResponseEntity<Map<String, Object>> answer = call(HttpMethod.POST,
                "/api/v1/interviews/" + interviewId + "/feedback", interviewer.token(),
                feedbackBody(UUID.fromString((String) criteria.get(0).get("id")), score,
                        UUID.fromString((String) criteria.get(1).get("id")), score));
        assertThat(answer.getStatusCode()).as("feedback: %s", answer.getBody()).isEqualTo(HttpStatus.OK);
    }
}

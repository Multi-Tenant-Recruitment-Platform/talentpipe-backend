package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.talentpipe.ai.ContentHash;
import com.talentpipe.ai.EmbeddingResult;
import com.talentpipe.ai.EmbeddingVector;
import com.talentpipe.ai.Sha256ContentHasher;
import com.talentpipe.candidate.embedding.CvEmbeddingRepository;
import com.talentpipe.job.embedding.JobEmbeddingRepository;
import com.talentpipe.job.embedding.JobEmbeddingRepository.VacancyKey;
import com.talentpipe.matching.scoring.ApplicationMatchScoreRepository;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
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
 * Recruiter applicant dashboard and review panel powered directly by {@code pgvector}
 * embeddings ({@code cv_embeddings} and {@code job_embeddings}, V32/V33).
 */
class ApplicantDashboardIntegrationTest extends AbstractJobIntegrationTest {

    private static final int DIMS = 768;
    private static final String MODEL = "gemini-embedding-001";
    private static final ContentHash HASH = Sha256ContentHasher.hash("dashboard-test");

    @TempDir
    static Path uploads;

    @DynamicPropertySource
    static void uploadsDir(DynamicPropertyRegistry registry) {
        registry.add("talentpipe.storage.upload-dir", () -> uploads.toString());
    }

    @Autowired
    private CvEmbeddingRepository cvEmbeddings;

    @Autowired
    private JobEmbeddingRepository jobEmbeddings;

    @Autowired
    private ApplicationMatchScoreRepository matchScores;

    private Workspace company;
    private Object vacancyId;

    @BeforeEach
    void aPublishedVacancy() {
        company = newWorkspace("Lumora Labs");
        vacancyId = createPublished(company.adminToken(), "Backend Engineer").get("id");
        seedJobEmbedding(UUID.fromString(vacancyId.toString()), company.tenantId());
        // Its interview rounds can take candidates; InterviewScorecardIntegrationTest covers the ones that can't.
        defineEveryScorecard(company.adminToken(), vacancyId);
    }

    // -------------------------------------------------------------- live score

    @Test
    void aNewApplication_startsPendingScreening_andDisplaysLiveVectorScore() {
        String candidate = newCandidate("Nimal Perera");
        assertThat(uploadCv(candidate, "nimal.pdf", "cv").getStatusCode()).isEqualTo(HttpStatus.OK);
        Object applicationId = apply(candidate);
        seedCvScore(applicationId, 82);

        Map<String, Object> row = onlyRow(list(company.adminToken(), ""));

        assertThat(row).containsEntry("applicationId", applicationId);
        assertThat(row).containsEntry("candidateName", "Nimal Perera");
        assertThat(row).containsEntry("scoreStatus", "SCORED");
        assertThat(row).containsEntry("score", 82);
        assertThat(row).containsEntry("semanticMatch", 82);
        assertThat(row).containsEntry("reviewStatus", "AUTO_ADVANCED");
        assertThat(jdbc.queryForList("SELECT event_type FROM application_stage_events "
                + "WHERE application_id = ?::uuid ORDER BY created_at, id", String.class, applicationId))
                .containsExactly("SUBMITTED", "AI_SCREENED");
    }

    @Test
    void anApplicationWithoutEmbeddings_showsPendingAndNullScore() {
        Object applicationId = apply(newCandidate("Kamal Silva"));

        Map<String, Object> row = onlyRow(list(company.adminToken(), ""));
        assertThat(row)
                .containsEntry("applicationId", applicationId)
                .containsEntry("reviewStatus", "PENDING_SCREENING")
                .containsEntry("scoreStatus", "PENDING")
                .containsEntry("score", null)
                .containsEntry("semanticMatch", null);
    }

    // ---------------------------------------------------------------- ranking

    @Test
    void theList_isRankedByGroup_thenByLiveVectorScore_andTheCountsAddUp() {
        Object low = setReviewWithScore(applyWithCv("Ruwan Low"), "REJECTED", 40);
        Object manual = setReviewWithScore(applyWithCv("Mala Manual"), "MANUAL_REVIEW", 75);
        Object auto85 = setReviewWithScore(applyWithCv("Amal Eighty"), "AUTO_ADVANCED", 85);
        Object byRecruiter = setReviewWithScore(applyWithCv("Rani Recruiter"), "ADVANCED_BY_RECRUITER", 60);
        Object auto92 = setReviewWithScore(applyWithCv("Bimal Ninety"), "AUTO_ADVANCED", 92);

        Map<String, Object> page = list(company.adminToken(), "");

        assertThat(ids(page)).containsExactly(auto92, auto85, byRecruiter, manual, low);
        assertThat(counts(page))
                .containsEntry("all", 5)
                .containsEntry("autoAdvanced", 3)
                .containsEntry("advancedByRecruiter", 1)
                .containsEntry("manualReview", 1)
                .containsEntry("rejected", 1)
                .containsEntry("pending", 0);
    }

    @Test
    void theBands_andPaging_keepTheRankedOrder() {
        Object low = setReviewWithScore(applyWithCv("Ruwan Low"), "REJECTED", 40);
        Object autoLow = setReviewWithScore(applyWithCv("Saman AutoLow"), "AUTO_REJECTED", 45);
        Object manual = setReviewWithScore(applyWithCv("Mala Manual"), "MANUAL_REVIEW", 75);
        Object auto85 = setReviewWithScore(applyWithCv("Amal Eighty"), "AUTO_ADVANCED", 85);
        Object byRecruiter = setReviewWithScore(applyWithCv("Rani Recruiter"), "ADVANCED_BY_RECRUITER", 60);
        Object auto92 = setReviewWithScore(applyWithCv("Bimal Ninety"), "AUTO_ADVANCED", 92);

        assertThat(rows(list(company.adminToken(), "?band=auto"))).extracting(r -> r.get("applicationId"))
                .containsExactly(auto92, auto85, byRecruiter);
        assertThat(ids(list(company.adminToken(), "?band=manual"))).containsExactly(manual);
        assertThat(ids(list(company.adminToken(), "?band=rejected"))).containsExactly(autoLow, low);
        assertThat(counts(list(company.adminToken(), ""))).containsEntry("rejected", 2);
        assertThat(ids(list(company.adminToken(), "?size=2&page=1"))).containsExactly(byRecruiter, manual);
    }

    @Test
    void search_findsByNameOrEmail_andTreatsWildcardsAsText() {
        apply(newCandidate("Nimal Perera"));
        apply(newCandidate("Kamal Silva"));

        assertThat(rows(list(company.adminToken(), "?q=perera"))).hasSize(1);
        assertThat(rows(list(company.adminToken(), "?q=" + "%25"))).isEmpty();
        assertThat(rows(list(company.adminToken(), "?q=example.com"))).hasSize(2);
    }

    @Test
    void hybridScoring_usesGeminiCalibrationAndSkills_andMatchesAcrossAllThreeScreens() {
        Map<String, Object> jobBody = completeVacancy("Cloud Platform Engineer");
        jobBody.put("status", "PUBLISHED");
        jobBody.put("requiredSkills", List.of("Java", "Spring Boot"));
        jobBody.put("toolsAndTechnologies", List.of("Docker", "AWS"));
        jobBody.put("preferredSkills", List.of("Kubernetes"));
        UUID hybridJobId = UUID.fromString(create(company.adminToken(), jobBody).get("id").toString());
        seedJobEmbedding(hybridJobId, company.tenantId());

        UUID strongAppId = applyWithExtractedCv(hybridJobId, "Strong Dev",
                "Senior engineer experienced with Java, Spring Boot, Docker, AWS, and K8s.");
        UUID partialAppId = applyWithExtractedCv(hybridJobId, "Partial Dev",
                "Backend engineer experienced with Java and Spring Boot.");

        // Both CVs have identical raw cosine 0.846 (calibrated 60); only skill coverage separates them.
        seedCvScoreForJob(strongAppId, hybridJobId, 60);
        seedCvScoreForJob(partialAppId, hybridJobId, 60);

        List<Map<String, Object>> listRows = rows(
                call(HttpMethod.GET, "/api/v1/jobs/" + hybridJobId + "/applicants?sort=score&direction=desc",
                        company.adminToken(), null).getBody());
        assertThat(listRows).hasSize(2);
        // Strong: 0.55*60 + 0.30*100 + 0.15*100 = 78
        assertThat(listRows.get(0))
                .containsEntry("applicationId", strongAppId.toString())
                .containsEntry("score", 78)
                .containsEntry("semanticMatch", 60)
                .containsEntry("matchedSkills", List.of("Java", "Spring Boot", "Docker", "AWS", "Kubernetes"))
                .containsEntry("missingSkills", List.of());

        // Partial: 0.55*60 + 0.30*50 + 0.15*0 = 48
        assertThat(listRows.get(1))
                .containsEntry("applicationId", partialAppId.toString())
                .containsEntry("score", 48)
                .containsEntry("semanticMatch", 60)
                .containsEntry("matchedSkills", List.of("Java", "Spring Boot"))
                .containsEntry("missingSkills", List.of("Docker", "AWS", "Kubernetes"));

        // Review panel and pipeline board read the exact same stored score.
        @SuppressWarnings("unchecked")
        Map<String, Object> strongReviewScore = (Map<String, Object>) review(company.adminToken(), strongAppId)
                .get("score");
        assertThat(strongReviewScore)
                .containsEntry("overallScore", 78)
                .containsEntry("semanticMatch", 60);

        List<Map<String, Object>> cards = maps(
                call(HttpMethod.GET, "/api/v1/jobs/" + hybridJobId + "/board?includeInactive=true",
                        company.adminToken(), null)
                        .getBody().get("cards"));
        assertThat(cards.get(0))
                .containsEntry("applicationId", strongAppId.toString())
                .containsEntry("score", 78)
                .containsEntry("semanticMatch", 60);
        assertThat(cards.get(1))
                .containsEntry("applicationId", partialAppId.toString())
                .containsEntry("score", 48)
                .containsEntry("semanticMatch", 60);
    }

    @Test
    void sortBySemanticMatch_ordersByCalibratedVectorScore_andKeepsNullsLast() {
        Object unscored = apply(newCandidate("Zero Vector"));
        Object low = applyWithCv("Low Match");
        seedCvScore(low, 25);
        Object high = applyWithCv("High Match");
        seedCvScore(high, 88);

        assertThat(ids(list(company.adminToken(), "?sort=semanticMatch&direction=desc")))
                .containsExactly(high, low, unscored);
        assertThat(ids(list(company.adminToken(), "?sort=semanticMatch&direction=asc")))
                .containsExactly(low, high, unscored);
    }

    @Test
    void blindMode_hidesNamesAndEmails_andSearchCannotReachBehindIt() {
        jdbc.update("UPDATE job_vacancies SET blind_mode_enabled = true WHERE id = ?::uuid", vacancyId);
        apply(newCandidate("Nimal Perera"));

        Map<String, Object> page = list(company.adminToken(), "?q=nobody&sort=name");

        assertThat(page).containsEntry("blindMode", true);
        Map<String, Object> row = onlyRow(page);
        assertThat(row).containsEntry("candidateName", "Applicant #1");
        assertThat(row.get("email")).isNull();
    }

    // ---------------------------------------------------------------- polling

    @Test
    void theSummary_movesWhenSomeoneApplies() {
        Map<String, Object> before = summary(company.adminToken());
        assertThat(counts(before)).containsEntry("all", 0);
        assertThat(before.get("lastChangedAt")).isNull();

        apply(newCandidate("Nimal Perera"));

        Map<String, Object> after = summary(company.adminToken());
        assertThat(counts(after)).containsEntry("all", 1);
        assertThat(after.get("lastChangedAt")).isNotNull();
    }

    // ----------------------------------------------------------------- access

    @Test
    void anotherCompany_cannotSeeTheApplicants_itGetsNotFound() {
        Workspace other = newWorkspace("Serendib Partners");

        assertThat(statusOf(HttpMethod.GET, applicantsPath(""), other.adminToken())).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(statusOf(HttpMethod.GET, applicantsPath("/summary"), other.adminToken()))
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void anInterviewerWhoDoesNotWorkOnTheVacancy_getsNotFound() {
        String interviewer = newMember(company, "INTERVIEWER");

        assertThat(statusOf(HttpMethod.GET, applicantsPath(""), interviewer)).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void anUnknownBand_isABadRequest() {
        assertThat(statusOf(HttpMethod.GET, applicantsPath("?band=shortlisted"), company.adminToken()))
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    // ------------------------------------------------- the older status change

    @Test
    void theOlderStatusChange_keepsItsResponse_andNowWritesTheDecisionIntoTheHistory() {
        Object applicationId = apply(newCandidate("Nimal Perera"));

        ResponseEntity<Map<String, Object>> response = call(HttpMethod.PATCH,
                "/api/v1/applications/" + applicationId + "/status", company.adminToken(),
                Map.of("status", "SHORTLISTED"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("status", "SHORTLISTED").containsKey("jobTitle");
        assertThat(onlyRow(list(company.adminToken(), ""))).containsEntry("reviewStatus", "ADVANCED_BY_RECRUITER");
        Map<String, Object> decision = jdbc.queryForMap("SELECT event_type, actor_user_id FROM application_stage_events "
                + "WHERE application_id = ?::uuid ORDER BY created_at DESC, id LIMIT 1", applicationId);
        assertThat(decision).containsEntry("event_type", "SHORTLISTED");
        assertThat(decision.get("actor_user_id")).isNotNull();
    }

    // --------------------------------------------------------- vacancy overview

    @Test
    void theOverview_listsPublishedVacancies_withTheirCounts() {
        apply(newCandidate("Nimal Perera"));
        createPublished(company.adminToken(), "Nobody Applied Yet");

        List<Map<String, Object>> published = vacancies(company.adminToken(), "");

        assertThat(published).extracting(v -> v.get("title")).containsExactly("Backend Engineer", "Nobody Applied Yet");
        assertThat(counts(published.get(0))).containsEntry("all", 1);
        assertThat(counts(published.get(1))).containsEntry("all", 0);
    }

    @Test
    void theClosedTab_listsClosedVacancies_andArchivedOnesAreNeverListed() {
        Object closed = createPublished(company.adminToken(), "Closed Role").get("id");
        advance(company.adminToken(), closed, "close");
        Object archived = createPublished(company.adminToken(), "Archived Role").get("id");
        advance(company.adminToken(), archived, "close", "archive");

        assertThat(vacancies(company.adminToken(), "?status=closed")).extracting(v -> v.get("title"))
                .containsExactly("Closed Role");
        assertThat(vacancies(company.adminToken(), "")).extracting(v -> v.get("title"))
                .containsExactly("Backend Engineer");
    }

    @Test
    void theOverview_showsAnInterviewerOnlyWhatTheyWorkOn_andAnotherCompanyNothing() {
        assertThat(vacancies(newMember(company, "INTERVIEWER"), "")).isEmpty();
        assertThat(vacancies(newWorkspace("Serendib Partners").adminToken(), "")).isEmpty();
        assertThat(statusOf(HttpMethod.GET, "/api/v1/applicants/vacancies?status=archived", company.adminToken()))
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    // -------------------------------------------------------- one application

    @Test
    void theReview_showsTheCandidate_liveVectorScore_theStages_andTheHistory() {
        Object applicationId = applyWithCv("Nimal Perera");
        seedCvScore(applicationId, 78);

        Map<String, Object> review = review(company.adminToken(), applicationId);

        Map<?, ?> candidate = (Map<?, ?>) review.get("candidate");
        assertThat(candidate.get("name")).isEqualTo("Nimal Perera");
        assertThat((String) candidate.get("email")).startsWith("nimal.perera-");
        assertThat(candidate.get("phone")).isEqualTo("+94 77 123 4567");

        @SuppressWarnings("unchecked")
        Map<String, Object> score = (Map<String, Object>) review.get("score");
        assertThat(score)
                .containsEntry("status", "SCORED")
                .containsEntry("overallScore", 78)
                .containsEntry("semanticMatch", 78)
                .containsEntry("outcome", "MANUAL_REVIEW")
                .containsEntry("autoThresholdUsed", 80)
                .containsEntry("manualThresholdUsed", 70)
                .containsEntry("modelVersion", MODEL)
                .containsKeys("matchedSkills", "missingSkills")
                .doesNotContainKeys("summary", "strengths", "gaps", "criteria");

        assertThat(maps(review.get("stages")).stream().map(stage -> stage.get("type")).toList())
                .containsExactly("POST_APPLICATION", "SCREENING", "INTERVIEW", "ONBOARD");
        assertThat(maps(review.get("history")).stream().map(line -> line.get("type")).toList())
                .containsExactly("SUBMITTED", "AI_SCREENED");
    }

    @Test
    void inBlindMode_theReviewHidesWhoTheCandidateIs() {
        jdbc.update("UPDATE job_vacancies SET blind_mode_enabled = true WHERE id = ?::uuid", vacancyId);
        Object applicationId = apply(newCandidate("Nimal Perera"));

        Map<?, ?> candidate = (Map<?, ?>) review(company.adminToken(), applicationId).get("candidate");

        assertThat(candidate.get("name")).isEqualTo("Applicant #1");
        assertThat(candidate.get("email")).isNull();
        assertThat(candidate.get("phone")).isNull();
        assertThat(candidate.get("location")).isNull();
    }

    /** The switch can also be the company's own, with the vacancy's left off (BR-9). */
    @Test
    void companyWideBlindMode_hidesTheCandidateOnEveryReviewScreen_andRefusesTheOriginalCv() {
        assertThat(call(HttpMethod.PATCH, "/api/v1/tenant/settings", company.adminToken(),
                Map.of("blindScreeningEnabled", true)).getStatusCode()).isEqualTo(HttpStatus.OK);
        String candidate = newCandidate("Nimal Perera");
        assertThat(uploadCv(candidate, "nimal-perera.pdf", "cv").getStatusCode()).isEqualTo(HttpStatus.OK);
        Object applicationId = apply(candidate);
        jdbc.update("UPDATE candidate_cvs SET extraction_status = 'EXTRACTED', text_extracted_at = now(), "
                + "extracted_text = 'NIMAL PERERA, University of Moratuwa. Seven years building Java' "
                + "WHERE id = (SELECT cv_id FROM applications WHERE id = ?::uuid)", applicationId);

        Map<String, Object> review = review(company.adminToken(), applicationId);

        assertThat(String.valueOf(review)).contains("Seven years building Java")
                .doesNotContainIgnoringCase("nimal").doesNotContainIgnoringCase("moratuwa");
        assertThat(String.valueOf(list(company.adminToken(), ""))).doesNotContainIgnoringCase("nimal");
        assertThat(statusOf(HttpMethod.GET, "/api/v1/applications/" + applicationId + "/cv", company.adminToken()))
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void anApplicationOutsideTheCallersScope_isNotFound() {
        Object applicationId = apply(newCandidate("Nimal Perera"));
        String path = "/api/v1/applications/" + applicationId + "/review";

        assertThat(statusOf(HttpMethod.GET, path, newWorkspace("Serendib Partners").adminToken()))
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(statusOf(HttpMethod.GET, path, newMember(company, "INTERVIEWER"))).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(statusOf(HttpMethod.GET, "/api/v1/applications/" + applicationId + "/cv", company.adminToken()))
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void theCv_isTheOneTheCandidateAppliedWith_evenAfterTheyReplaceIt() {
        String candidate = newCandidate("Nimal Perera");
        assertThat(uploadCv(candidate, "nimal-v1.pdf", "first").getStatusCode()).isEqualTo(HttpStatus.OK);
        Object applicationId = apply(candidate);
        assertThat(uploadCv(candidate, "nimal-v2.pdf", "second").getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<byte[]> cv = rest.exchange("/api/v1/applications/" + applicationId + "/cv?disposition=inline",
                HttpMethod.GET, new HttpEntity<>(bearer(company.adminToken())), byte[].class);

        assertThat(cv.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(new String(cv.getBody(), StandardCharsets.UTF_8)).isEqualTo("%PDF-1.4 first");
        assertThat(cv.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
        assertThat(cv.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).startsWith("inline").contains("nimal-v1.pdf");
        assertThat(((Map<?, ?>) review(company.adminToken(), applicationId).get("cv")).get("fileName"))
                .isEqualTo("nimal-v1.pdf");
    }

    // -------------------------------------------------- moving on to interview

    @Test
    void aRecruiter_sendsAManualReviewApplicant_toInterview_andItIsRecorded() {
        Object applicationId = apply(newCandidate("Nimal Perera"));
        jdbc.update("UPDATE applications SET review_status = 'MANUAL_REVIEW' WHERE id = ?::uuid", applicationId);
        long version = ((Number) ((Map<?, ?>) review(company.adminToken(), applicationId).get("application"))
                .get("version")).longValue();

        ResponseEntity<Map<String, Object>> response = advance(company.adminToken(), applicationId, version);

        assertThat(response.getStatusCode()).as("advance: %s", response.getBody()).isEqualTo(HttpStatus.OK);
        Map<?, ?> application = (Map<?, ?>) response.getBody().get("application");
        assertThat(application.get("reviewStatus")).isEqualTo("ADVANCED_BY_RECRUITER");
        assertThat(application.get("status")).isEqualTo("SHORTLISTED");
        assertThat(application.get("decidedAt")).isNotNull();
        assertThat(stageTypeOf(response.getBody())).isEqualTo("INTERVIEW");
    }

    @Test
    void aNewApplicant_canBeSentToInterview() {
        Object applicationId = apply(newCandidate("Nimal Perera"));
        long version = ((Number) ((Map<?, ?>) review(company.adminToken(), applicationId).get("application"))
                .get("version")).longValue();

        ResponseEntity<Map<String, Object>> response = advance(company.adminToken(), applicationId, version);

        assertThat(response.getStatusCode()).as("advance: %s", response.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(((Map<?, ?>) response.getBody().get("application")).get("reviewStatus"))
                .isEqualTo("ADVANCED_BY_RECRUITER");
        assertThat(stageTypeOf(response.getBody())).isEqualTo("INTERVIEW");
    }

    @Test
    void applicantsAlreadyDecidedOn_cannotBeSentToInterview() {
        Object applicationId = apply(newCandidate("Nimal Perera"));
        for (String status : List.of("AUTO_ADVANCED", "ADVANCED_BY_RECRUITER", "REJECTED", "WITHDRAWN")) {
            jdbc.update("UPDATE applications SET review_status = ? WHERE id = ?::uuid", status, applicationId);
            long version = jdbc.queryForObject("SELECT version FROM applications WHERE id = ?::uuid", Long.class,
                    applicationId);

            assertThat(advance(company.adminToken(), applicationId, version).getStatusCode()).as(status)
                    .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        }
    }

    @Test
    void aDecisionOnAStaleCopy_isRefusedWithAConflict() {
        Object applicationId = apply(newCandidate("Nimal Perera"));
        jdbc.update("UPDATE applications SET review_status = 'MANUAL_REVIEW' WHERE id = ?::uuid", applicationId);
        long version = jdbc.queryForObject("SELECT version FROM applications WHERE id = ?::uuid", Long.class,
                applicationId);

        ResponseEntity<Map<String, Object>> response = advance(company.adminToken(), applicationId, version - 1);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).containsEntry("code", "CONCURRENT_UPDATE");
    }

    @Test
    void onlyThoseWhoMayMoveApplicants_canSendThemToInterview() {
        Object applicationId = apply(newCandidate("Nimal Perera"));
        jdbc.update("UPDATE applications SET review_status = 'MANUAL_REVIEW' WHERE id = ?::uuid", applicationId);

        assertThat(advance(newMember(company, "INTERVIEWER"), applicationId, 0).getStatusCode())
                .isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
        assertThat(advance(newWorkspace("Serendib Partners").adminToken(), applicationId, 0).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void overrideDecision_overridesAutoRejected_enforcesScopeVersionAndHistory() {
        Object applicationId = applyWithCv("Nimal Perera");
        seedCvScore(applicationId, 45);
        long version = jdbc.queryForObject("SELECT version FROM applications WHERE id = ?::uuid", Long.class,
                applicationId);
        assertThat(jdbc.queryForObject("SELECT review_status FROM applications WHERE id = ?::uuid",
                String.class, applicationId)).isEqualTo("AUTO_REJECTED");

        String path = "/api/v1/applications/" + applicationId + "/override-decision";
        assertThat(call(HttpMethod.POST, path, newWorkspace("Serendib Partners").adminToken(),
                Map.of("targetStatus", "ADVANCED_BY_RECRUITER", "version", version, "reason", "Referral"))
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, path, newMember(company, "INTERVIEWER"),
                Map.of("targetStatus", "ADVANCED_BY_RECRUITER", "version", version, "reason", "Referral"))
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, path, company.adminToken(),
                Map.of("targetStatus", "MANUAL_REVIEW", "version", version, "reason", "Not allowed"))
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.POST, path, company.adminToken(),
                Map.of("targetStatus", "ADVANCED_BY_RECRUITER", "version", version - 1, "reason", "Stale"))
                .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        ResponseEntity<Map<String, Object>> ok = call(HttpMethod.POST, path, company.adminToken(),
                Map.of("targetStatus", "ADVANCED_BY_RECRUITER", "version", version,
                        "reason", "Strong GitHub portfolio"));
        assertThat(ok.getStatusCode()).as("override: %s", ok.getBody()).isEqualTo(HttpStatus.OK);
        Map<?, ?> app = (Map<?, ?>) ok.getBody().get("application");
        assertThat(app.get("reviewStatus")).isEqualTo("ADVANCED_BY_RECRUITER");
        assertThat(app.get("status")).isEqualTo("SHORTLISTED");
        assertThat(stageTypeOf(ok.getBody())).isEqualTo("INTERVIEW");
        assertThat(jdbc.queryForList("SELECT event_type FROM application_stage_events "
                + "WHERE application_id = ?::uuid ORDER BY created_at, id", String.class, applicationId))
                .containsExactly("SUBMITTED", "AI_SCREENED", "DECISION_OVERRIDDEN");
    }

    // ---------------------------------------------------------------- helpers

    private void seedJobEmbedding(UUID jobId, UUID tenantId) {
        float[] basis = new float[DIMS];
        basis[0] = 1.0f;
        jobEmbeddings.upsert(new VacancyKey(jobId, tenantId), HASH,
                new EmbeddingResult(EmbeddingVector.of(basis, DIMS), MODEL));
    }

    private void seedCvScore(Object applicationId, int targetScorePercent) {
        seedCvScoreForJob(applicationId, UUID.fromString(vacancyId.toString()), targetScorePercent);
    }

    private void seedCvScoreForJob(Object applicationId, UUID jobId, int targetScorePercent) {
        UUID cvId = jdbc.queryForObject("SELECT cv_id FROM applications WHERE id = ?::uuid", UUID.class, applicationId);
        // Map desired calibrated [0, 100] back into gemini-embedding-001's [0.75, 0.91] band.
        double cos = 0.75 + (targetScorePercent / 100.0) * (0.91 - 0.75);
        double sin = Math.sqrt(Math.max(0.0, 1.0 - cos * cos));
        float[] vector = new float[DIMS];
        vector[0] = (float) cos;
        vector[1] = (float) sin;
        cvEmbeddings.upsert(cvId, HASH, new EmbeddingResult(EmbeddingVector.of(vector, DIMS), MODEL));
        matchScores.recomputeForJob(company.tenantId(), jobId);
    }

    private UUID applyWithExtractedCv(UUID jobId, String fullName, String extractedText) {
        String candidate = newCandidate(fullName);
        assertThat(uploadCv(candidate, "cv.pdf", fullName).getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<Map<String, Object>> response =
                call(HttpMethod.POST, "/api/v1/applications/jobs/" + jobId, candidate, null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID appId = UUID.fromString(response.getBody().get("id").toString());
        jdbc.update("UPDATE candidate_cvs SET extracted_text = ?, extraction_status = 'EXTRACTED', "
                + "text_extracted_at = now() WHERE id = (SELECT cv_id FROM applications WHERE id = ?)",
                extractedText, appId);
        return appId;
    }

    private Object setReviewWithScore(Object applicationId, String reviewStatus, int score) {
        jdbc.update("UPDATE applications SET review_status = ? WHERE id = ?::uuid", reviewStatus, applicationId);
        seedCvScore(applicationId, score);
        return applicationId;
    }

    private Object applyWithCv(String fullName) {
        String candidate = newCandidate(fullName);
        assertThat(uploadCv(candidate, "cv.pdf", fullName).getStatusCode()).isEqualTo(HttpStatus.OK);
        return apply(candidate);
    }

    private String applicantsPath(String suffix) {
        return "/api/v1/jobs/" + vacancyId + "/applicants" + suffix;
    }

    private ResponseEntity<Map<String, Object>> advance(String token, Object applicationId, long version) {
        return call(HttpMethod.POST, "/api/v1/applications/" + applicationId + "/advance-to-interview", token,
                Map.of("version", version));
    }

    private static Object stageTypeOf(Map<String, Object> review) {
        Object current = review.get("currentStageId");
        return maps(review.get("stages")).stream().filter(stage -> stage.get("id").equals(current))
                .map(stage -> stage.get("type")).findFirst().orElse(null);
    }

    private List<Map<String, Object>> vacancies(String token, String query) {
        ResponseEntity<List<Map<String, Object>>> response = callForList("/api/v1/applicants/vacancies" + query, token);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private Map<String, Object> review(String token, Object applicationId) {
        ResponseEntity<Map<String, Object>> response =
                call(HttpMethod.GET, "/api/v1/applications/" + applicationId + "/review", token, null);
        assertThat(response.getStatusCode()).as("review: %s", response.getBody()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private ResponseEntity<String> uploadCv(String candidateToken, String fileName, String content) {
        MultiValueMap<String, Object> form = profileForm(candidateToken);
        HttpHeaders pdf = new HttpHeaders();
        pdf.setContentType(MediaType.APPLICATION_PDF);
        byte[] bytes = ("%PDF-1.4 " + content).getBytes(StandardCharsets.UTF_8);
        form.add("cv", new HttpEntity<>(new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return fileName;
            }
        }, pdf));
        return saveProfile(candidateToken, form);
    }

    private MultiValueMap<String, Object> profileForm(String candidateToken) {
        Map<String, Object> me = call(HttpMethod.GET, "/api/v1/candidates/me", candidateToken, null).getBody();
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("fullName", me.get("fullName"));
        form.add("email", me.get("email"));
        form.add("identityCardNumber", "200012345678");
        form.add("phone", "+94 77 123 4567");
        form.add("addToTalentPool", "true");
        return form;
    }

    private ResponseEntity<String> saveProfile(String candidateToken, MultiValueMap<String, Object> form) {
        HttpHeaders headers = bearer(candidateToken);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return rest.exchange("/api/v1/candidates/me", HttpMethod.PUT, new HttpEntity<>(form, headers), String.class);
    }

    private Map<String, Object> list(String token, String query) {
        ResponseEntity<Map<String, Object>> response = call(HttpMethod.GET, applicantsPath(query), token, null);
        assertThat(response.getStatusCode()).as("list: %s", response.getBody()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private Map<String, Object> summary(String token) {
        ResponseEntity<Map<String, Object>> response = call(HttpMethod.GET, applicantsPath("/summary"), token, null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> maps(Object value) {
        return (List<Map<String, Object>>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Map<String, Object> page) {
        return (List<Map<String, Object>>) page.get("content");
    }

    private static Map<String, Object> onlyRow(Map<String, Object> page) {
        assertThat(rows(page)).hasSize(1);
        return rows(page).get(0);
    }

    private static List<Object> ids(Map<String, Object> page) {
        return rows(page).stream().map(row -> row.get("applicationId")).toList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> counts(Map<String, Object> page) {
        return (Map<String, Object>) page.get("counts");
    }

    private Object apply(String candidateToken) {
        ResponseEntity<Map<String, Object>> response =
                call(HttpMethod.POST, "/api/v1/applications/jobs/" + vacancyId, candidateToken, null);
        assertThat(response.getStatusCode()).as("apply: %s", response.getBody()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().get("id");
    }

    private String newCandidate(String fullName) {
        String email = fullName.toLowerCase().replace(' ', '.') + "-"
                + UUID.randomUUID().toString().substring(0, 6) + "@example.com";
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
        ResponseEntity<Map<String, Object>> login = loginResponse(null, email, PASSWORD);
        assertThat(login.getStatusCode()).as("login: %s", login.getBody()).isEqualTo(HttpStatus.OK);
        return (String) login.getBody().get("accessToken");
    }
}

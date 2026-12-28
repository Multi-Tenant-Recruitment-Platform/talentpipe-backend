package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.talentpipe.ai.ContentHash;
import com.talentpipe.ai.CvEmbeddingUpdatedEvent;
import com.talentpipe.ai.EmbeddingResult;
import com.talentpipe.ai.EmbeddingVector;
import com.talentpipe.ai.JobEmbeddingUpdatedEvent;
import com.talentpipe.ai.Sha256ContentHasher;
import com.talentpipe.candidate.embedding.CvEmbeddingRepository;
import com.talentpipe.job.embedding.JobEmbeddingRepository;
import com.talentpipe.job.embedding.JobEmbeddingRepository.VacancyKey;
import com.talentpipe.job.event.VacancyPublishedOrUpdatedEvent;
import com.talentpipe.matching.scoring.ApplicationMatchScoreBackfill;
import com.talentpipe.matching.scoring.ApplicationMatchScoreRepository;
import com.talentpipe.matching.scoring.HybridMatchScorer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.context.ApplicationEventPublisher;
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
 * Verifies automatic {@code application_match_scores} updates via domain event listeners
 * and startup {@link ApplicationMatchScoreBackfill} (including {@code formula_version} changes)
 * without any manual recomputation calls.
 */
class ApplicationMatchScoreSyncIntegrationTest extends AbstractJobIntegrationTest {

    private static final int DIMS = 768;
    private static final String MODEL = "gemini-embedding-001";
    private static final ContentHash HASH = Sha256ContentHasher.hash("sync-test");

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
    private ApplicationMatchScoreRepository matchScoreRepository;

    @Autowired
    private HybridMatchScorer hybridScorer;

    @Autowired
    private ApplicationEventPublisher events;

    private Workspace company;
    private UUID jobId;

    @BeforeEach
    void setupVacancy() {
        company = newWorkspace("Sync Labs");
        Map<String, Object> body = completeVacancy("Platform Engineer");
        body.put("status", "PUBLISHED");
        body.put("requiredSkills", List.of("Java", "Spring Boot"));
        body.put("toolsAndTechnologies", List.of("Docker", "AWS"));
        body.put("preferredSkills", List.of("Kubernetes"));
        jobId = UUID.fromString(create(company.adminToken(), body).get("id").toString());
    }

    @Test
    void listeners_automaticallyCreateAndRefreshScoresWithoutManualRecompute() {
        CandidateWithCv first = createCandidateWithCv("First Dev", "Java Spring Boot Docker AWS Kubernetes");
        UUID firstAppId = submitApplication(first.token());
        assertThat(storedScore(firstAppId)).isNull();

        // Job embedding arrives first, then CV embedding event triggers automatic scoring.
        insertJobEmbedding(jobId, company.tenantId());
        events.publishEvent(new JobEmbeddingUpdatedEvent(company.tenantId(), jobId));
        assertThat(storedScore(firstAppId)).isNull();

        insertCvEmbedding(first.cvId(), 60);
        events.publishEvent(new CvEmbeddingUpdatedEvent(first.cvId()));
        // 0.55*60 + 0.30*100 + 0.15*100 = 78
        assertThat(storedScore(firstAppId))
                .containsEntry("final_score", 78)
                .containsEntry("semantic_match", 60)
                .containsEntry("formula_version", hybridScorer.formulaVersion());

        // Editing job skills and publishing VacancyPublishedOrUpdatedEvent refreshes stored scores.
        jdbc.update("UPDATE job_vacancies SET preferred_skills = ARRAY['Terraform']::text[] WHERE id = ?", jobId);
        events.publishEvent(new VacancyPublishedOrUpdatedEvent(jobId, company.tenantId()));
        // 0.55*60 + 0.30*100 + 0.15*0 = 63
        assertThat(storedScore(firstAppId))
                .containsEntry("final_score", 63)
                .containsEntry("semantic_match", 60);

        // New application submitted with an already-embedded CV scores automatically via ApplicationSubmittedEvent.
        CandidateWithCv second = createCandidateWithCv("Second Dev", "Java Spring Boot");
        insertCvEmbedding(second.cvId(), 60);
        UUID secondAppId = submitApplication(second.token());
        // 0.55*60 + 0.30*50 + 0.15*0 = 48
        assertThat(storedScore(secondAppId))
                .containsEntry("final_score", 48)
                .containsEntry("semantic_match", 60)
                .containsEntry("formula_version", hybridScorer.formulaVersion());
    }

    @Test
    void startupBackfill_populatesMissingRowsAndRecalculatesStaleFormulaVersion() {
        CandidateWithCv missing = createCandidateWithCv("Missing Row", "Java Spring Boot Docker AWS Kubernetes");
        UUID missingAppId = submitApplication(missing.token());
        CandidateWithCv stale = createCandidateWithCv("Stale Row", "Java Spring Boot Docker AWS Kubernetes");
        UUID staleAppId = submitApplication(stale.token());

        insertJobEmbedding(jobId, company.tenantId());
        insertCvEmbedding(missing.cvId(), 60);
        insertCvEmbedding(stale.cvId(), 60);

        // Simulate a row written under older weights/bounds (score 42, old formula_version).
        jdbc.update("""
                INSERT INTO application_match_scores (
                    application_id, tenant_id, job_id, cv_id,
                    final_score, semantic_match, raw_score, model_version, formula_version,
                    matched_skills, missing_skills
                ) VALUES (?, ?, ?, ?, 42, 42, 0.846, ?, 'old-formula-v0', '{}', '{}')
                """, staleAppId, company.tenantId(), jobId, stale.cvId(), MODEL);

        new ApplicationMatchScoreBackfill(matchScoreRepository).run(new DefaultApplicationArguments());

        assertThat(storedScore(missingAppId))
                .containsEntry("final_score", 78)
                .containsEntry("formula_version", hybridScorer.formulaVersion());
        assertThat(storedScore(staleAppId))
                .containsEntry("final_score", 78)
                .containsEntry("formula_version", hybridScorer.formulaVersion());

        // Second run finds zero missing or stale rows.
        assertThat(matchScoreRepository.recomputeMissing(200)).isZero();
    }

    @Test
    void modelVersionSwitch_deletesOrphanedScoreRowWhenCvLacksNewModel() {
        CandidateWithCv candidate = createCandidateWithCv("Old Model Dev", "Java Spring Boot");
        UUID appId = submitApplication(candidate.token());
        insertJobEmbedding(jobId, company.tenantId());

        // Seed a score row pointing to an old model version with no matching cv_embedding for MODEL.
        jdbc.update("""
                INSERT INTO application_match_scores (
                    application_id, tenant_id, job_id, cv_id,
                    final_score, semantic_match, raw_score, model_version, formula_version,
                    matched_skills, missing_skills
                ) VALUES (?, ?, ?, ?, 75, 70, 0.86, 'old-model-v0', ?, '{}', '{}')
                """, appId, company.tenantId(), jobId, candidate.cvId(), hybridScorer.formulaVersion());

        new ApplicationMatchScoreBackfill(matchScoreRepository).run(new DefaultApplicationArguments());

        assertThat(storedScore(appId)).isNull();
    }

    @Test
    void startupBackfill_containsRepositoryErrorsWithoutCrashingStartup() {
        ApplicationMatchScoreRepository failingRepo = Mockito.mock(ApplicationMatchScoreRepository.class);
        Mockito.when(failingRepo.recomputeMissing(Mockito.anyInt()))
                .thenThrow(new IllegalStateException("database temporarily unavailable"));

        new ApplicationMatchScoreBackfill(failingRepo).run(new DefaultApplicationArguments());

        Mockito.verify(failingRepo).recomputeMissing(200);
    }

    @Test
    void zeroVector_clampsNaNCosineDistanceToZeroInsteadOfOne() {
        CandidateWithCv candidate = createCandidateWithCv("Zero Vector Dev", "Java Spring Boot");
        UUID appId = submitApplication(candidate.token());
        insertJobEmbedding(jobId, company.tenantId());
        jdbc.update("""
                INSERT INTO cv_embeddings (cv_id, embedding, content_hash, model_version)
                VALUES (?, array_fill(0::real, ARRAY[768])::vector, ?, ?)
                """, candidate.cvId(), HASH.value(), MODEL);

        matchScoreRepository.recomputeForApplication(company.tenantId(), appId);

        assertThat(jdbc.queryForObject(
                "SELECT raw_score FROM application_match_scores WHERE application_id = ?",
                Double.class, appId))
                .isZero();
    }

    private Map<String, Object> storedScore(UUID applicationId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT final_score, semantic_match, formula_version FROM application_match_scores "
                        + "WHERE application_id = ?",
                applicationId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private void insertJobEmbedding(UUID vacancyId, UUID tenantId) {
        float[] basis = new float[DIMS];
        basis[0] = 1.0f;
        jobEmbeddings.upsert(new VacancyKey(vacancyId, tenantId), HASH,
                new EmbeddingResult(EmbeddingVector.of(basis, DIMS), MODEL));
    }

    private void insertCvEmbedding(UUID cvId, int targetSemanticPercent) {
        double cos = 0.75 + (targetSemanticPercent / 100.0) * (0.91 - 0.75);
        double sin = Math.sqrt(Math.max(0.0, 1.0 - cos * cos));
        float[] vector = new float[DIMS];
        vector[0] = (float) cos;
        vector[1] = (float) sin;
        cvEmbeddings.upsert(cvId, HASH, new EmbeddingResult(EmbeddingVector.of(vector, DIMS), MODEL));
    }

    private UUID submitApplication(String candidateToken) {
        ResponseEntity<Map<String, Object>> response =
                call(HttpMethod.POST, "/api/v1/applications/jobs/" + jobId, candidateToken, null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return UUID.fromString(response.getBody().get("id").toString());
    }

    private CandidateWithCv createCandidateWithCv(String fullName, String extractedText) {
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
        String token = (String) loginResponse(null, email, PASSWORD).getBody().get("accessToken");

        Map<String, Object> me = call(HttpMethod.GET, "/api/v1/candidates/me", token, null).getBody();
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("fullName", me.get("fullName"));
        form.add("email", me.get("email"));
        form.add("identityCardNumber", "200012345678");
        form.add("phone", "+94 77 123 4567");
        form.add("addToTalentPool", "true");
        HttpHeaders pdf = new HttpHeaders();
        pdf.setContentType(MediaType.APPLICATION_PDF);
        byte[] bytes = ("%PDF-1.4 " + fullName).getBytes(StandardCharsets.UTF_8);
        form.add("cv", new HttpEntity<>(new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return "cv.pdf";
            }
        }, pdf));
        HttpHeaders headers = bearer(token);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        assertThat(rest.exchange("/api/v1/candidates/me", HttpMethod.PUT, new HttpEntity<>(form, headers),
                String.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        UUID cvId = jdbc.queryForObject(
                "SELECT cv.id FROM candidate_cvs cv JOIN candidates c ON c.id = cv.candidate_id "
                        + "WHERE c.email = ? ORDER BY cv.created_at DESC LIMIT 1",
                UUID.class, email);
        jdbc.update("UPDATE candidate_cvs SET extracted_text = ?, extraction_status = 'EXTRACTED', "
                + "text_extracted_at = now() WHERE id = ?", extractedText, cvId);
        return new CandidateWithCv(token, cvId);
    }

    private record CandidateWithCv(String token, UUID cvId) {
    }
}

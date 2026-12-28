package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;

import com.talentpipe.ai.EmbeddingClient;
import com.talentpipe.ai.EmbeddingKind;
import com.talentpipe.ai.EmbeddingResult;
import com.talentpipe.ai.EmbeddingSyncCoordinator;
import com.talentpipe.ai.EmbeddingUnavailableException;
import com.talentpipe.ai.EmbeddingVector;
import com.talentpipe.candidate.embedding.CvEmbeddingBackfillSource;
import com.talentpipe.candidate.embedding.CvEmbeddingTarget;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.candidate.extraction.CvExtractionRecorder;
import com.talentpipe.integration.EmbeddingFlowIntegrationTest.FakeEmbeddingConfig.FakeEmbeddingClient;
import com.talentpipe.job.embedding.JobEmbeddingBackfillSource;
import com.talentpipe.job.embedding.JobEmbeddingRepository.VacancyKey;
import com.talentpipe.job.embedding.JobEmbeddingTarget;
import com.talentpipe.matching.PendingEmbeddingBackfill;
import com.talentpipe.matching.scoring.ApplicationMatchScoreRepository;
import com.talentpipe.ai.ExtractedCvResult;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * End-to-end integration tests for embedding generation, idempotency, failure isolation,
 * backfill, and recruiter comparison endpoints against {@code pgvector/pgvector:pg15}.
 */
@Import(EmbeddingFlowIntegrationTest.FakeEmbeddingConfig.class)
class EmbeddingFlowIntegrationTest extends AbstractJobIntegrationTest {

    private static final int DIMS = 768;
    private static final String MODEL = "fake-embed-v1";

    @Autowired
    private FakeEmbeddingClient fakeClient;

    @Autowired
    private CvExtractionRecorder extractionRecorder;

    @Autowired
    private EmbeddingSyncCoordinator coordinator;

    @Autowired
    private CvEmbeddingTarget cvTarget;

    @Autowired
    private JobEmbeddingTarget jobTarget;

    @Autowired
    private ObjectProvider<EmbeddingClient> clientProvider;

    @Autowired
    private CvEmbeddingBackfillSource cvBackfill;

    @Autowired
    private JobEmbeddingBackfillSource jobBackfill;

    @Autowired
    private ApplicationMatchScoreRepository matchScoreRepository;

    private Workspace companyA;
    private Workspace companyB;

    @BeforeEach
    void setupWorkspacesAndClient() {
        fakeClient.reset();
        companyA = newWorkspace("Alpha Corp");
        companyB = newWorkspace("Beta Corp");
    }

    @Test
    void publishJobAndCompare_handlesIdenticalUnrelatedOtherCompanyAndStatusRules() {
        Map<String, Object> jobA = createPublished(companyA.adminToken(), "Java Platform Engineer");
        UUID jobAId = UUID.fromString(jobA.get("id").toString());
        Map<String, Object> jobB = createPublished(companyB.adminToken(), "Java Platform Engineer");
        UUID jobBId = UUID.fromString(jobB.get("id").toString());
        Map<String, Object> draftJobA = create(companyA.adminToken(), completeVacancy("Draft Role"));
        UUID draftJobAId = UUID.fromString(draftJobA.get("id").toString());

        await().atMost(Duration.ofSeconds(5))
                .until(() -> countEmbeddings("job_embeddings", "job_id", jobAId) == 1L
                        && countEmbeddings("job_embeddings", "job_id", jobBId) == 1L);

        UUID matchingCv = insertExtractedCv(insertCandidate(true), true, "Java Spring Boot Engineer");
        UUID unrelatedCv = insertExtractedCv(insertCandidate(true), true, "Pastry Chef Bakery");
        UUID privateCv = insertExtractedCv(insertCandidate(false), true, "Java Spring Boot Engineer");
        UUID archivedApplicantCv = insertExtractedCv(insertCandidate(false), false, "Java Spring Boot Engineer");
        insertApplication(jobAId, companyA.tenantId(),
                jdbc.queryForObject("SELECT candidate_id FROM candidate_cvs WHERE id = ?", UUID.class,
                        archivedApplicantCv),
                archivedApplicantCv);

        assertThat(coordinator.sync(cvTarget, matchingCv)).isTrue();
        assertThat(coordinator.sync(cvTarget, unrelatedCv)).isTrue();
        // Same extracted text as matchingCv — copied by (content_hash, model_version) without re-calling AI.
        assertThat(coordinator.sync(cvTarget, privateCv)).isFalse();
        assertThat(coordinator.sync(cvTarget, archivedApplicantCv)).isFalse();
        assertThat(countEmbeddings("cv_embeddings", "cv_id", privateCv)).isOne();
        assertThat(countEmbeddings("cv_embeddings", "cv_id", archivedApplicantCv)).isOne();

        ResponseEntity<Map<String, Object>> ranked = call(
                HttpMethod.GET, "/api/v1/jobs/" + jobAId + "/cv-matches?limit=10", companyA.adminToken(), null);
        assertThat(ranked.getStatusCode()).isEqualTo(HttpStatus.OK);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> matches = (List<Map<String, Object>>) ranked.getBody().get("matches");
        assertThat(matches).hasSize(3);
        assertThat(matches).extracting(m -> UUID.fromString(m.get("cvId").toString()))
                .containsExactlyInAnyOrder(matchingCv, unrelatedCv, archivedApplicantCv)
                .doesNotContain(privateCv);

        ResponseEntity<Map<String, Object>> identical = call(
                HttpMethod.GET, "/api/v1/jobs/" + jobAId + "/cvs/" + matchingCv + "/match",
                companyA.adminToken(), null);
        ResponseEntity<Map<String, Object>> unrelated = call(
                HttpMethod.GET, "/api/v1/jobs/" + jobAId + "/cvs/" + unrelatedCv + "/match",
                companyA.adminToken(), null);
        ResponseEntity<Map<String, Object>> privateLookup = call(
                HttpMethod.GET, "/api/v1/jobs/" + jobAId + "/cvs/" + privateCv + "/match",
                companyA.adminToken(), null);
        ResponseEntity<Map<String, Object>> otherCompany = call(
                HttpMethod.GET, "/api/v1/jobs/" + jobBId + "/cvs/" + matchingCv + "/match",
                companyA.adminToken(), null);
        ResponseEntity<Map<String, Object>> draftLookup = call(
                HttpMethod.GET, "/api/v1/jobs/" + draftJobAId + "/cv-matches",
                companyA.adminToken(), null);

        assertThat(((Number) identical.getBody().get("rawScore")).doubleValue()).isEqualTo(1.0);
        // fake-embed-v1 uses [0, 1] linear calibration; matches Java + Spring Boot (2/2 core), misses Kubernetes (0/1 pref).
        assertThat(((Number) identical.getBody().get("score")).doubleValue()).isCloseTo(0.85, within(1e-9));
        assertThat((List<String>) identical.getBody().get("matchedSkills")).containsExactly("Java", "Spring Boot");
        assertThat((List<String>) identical.getBody().get("missingSkills")).containsExactly("Kubernetes");
        assertThat(((Number) unrelated.getBody().get("rawScore")).doubleValue()).isEqualTo(0.0);
        assertThat(((Number) unrelated.getBody().get("score")).doubleValue()).isEqualTo(0.0);
        assertThat(privateLookup.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(otherCompany.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(draftLookup.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        advance(companyA.adminToken(), jobAId, "close");
        assertThat(countEmbeddings("job_embeddings", "job_id", jobAId)).isOne();
        assertThat(call(HttpMethod.GET, "/api/v1/jobs/" + jobAId + "/cv-matches",
                companyA.adminToken(), null).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void unchangedCvAndNonSemanticJobEdits_doNotCallAiAgain() {
        Map<String, Object> job = createPublished(companyA.adminToken(), "Backend Engineer");
        UUID jobId = UUID.fromString(job.get("id").toString());
        await().atMost(Duration.ofSeconds(5))
                .until(() -> countEmbeddings("job_embeddings", "job_id", jobId) == 1L);
        int callsAfterPublish = fakeClient.callCount();

        Map<String, Object> nonSemanticEdit = completeVacancy("Backend Engineer");
        nonSemanticEdit.put("version", job.get("version"));
        nonSemanticEdit.put("applicationDeadline", LocalDate.now().plusDays(90).toString());
        nonSemanticEdit.put("openings", 5);
        nonSemanticEdit.put("pipelineTemplateId", job.get("pipelineTemplateId"));
        ResponseEntity<Map<String, Object>> updated = call(
                HttpMethod.PUT, "/api/v1/jobs/" + jobId, companyA.adminToken(), nonSemanticEdit);
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(coordinator.sync(jobTarget, new VacancyKey(jobId, companyA.tenantId()))).isFalse();
        assertThat(fakeClient.callCount()).isEqualTo(callsAfterPublish);

        Map<String, Object> semanticEdit = new java.util.HashMap<>(nonSemanticEdit);
        semanticEdit.put("version", updated.getBody().get("version"));
        semanticEdit.put("requiredSkills", List.of("Python", "FastAPI"));
        ResponseEntity<Map<String, Object>> semanticUpdated = call(
                HttpMethod.PUT, "/api/v1/jobs/" + jobId, companyA.adminToken(), semanticEdit);
        assertThat(semanticUpdated.getStatusCode()).isEqualTo(HttpStatus.OK);
        await().atMost(Duration.ofSeconds(5)).until(() -> fakeClient.callCount() == callsAfterPublish + 1);
        assertThat(countEmbeddings("job_embeddings", "job_id", jobId)).isOne();

        UUID cv1 = insertPendingCv(insertCandidate(true), true);
        extractionRecorder.recordExtracted(cv1, new ExtractedCvResult("Unique Java Spring CV", 21, 1, false));
        await().atMost(Duration.ofSeconds(5)).until(() -> countEmbeddings("cv_embeddings", "cv_id", cv1) == 1L);
        int callsAfterCv1 = fakeClient.callCount();

        assertThat(coordinator.sync(cvTarget, cv1)).isFalse();
        UUID cv2 = insertExtractedCv(insertCandidate(true), true, "Unique Java Spring CV");
        assertThat(coordinator.sync(cvTarget, cv2)).isFalse();
        assertThat(countEmbeddings("cv_embeddings", "cv_id", cv2)).isOne();
        assertThat(fakeClient.callCount()).isEqualTo(callsAfterCv1);
    }

    @Test
    void embeddingFailure_neverFailsJobPublishOrCvExtraction() {
        fakeClient.failWith((text, kind) -> {
            throw new EmbeddingUnavailableException("AI sidecar down");
        });

        Map<String, Object> published = createPublished(companyA.adminToken(), "Resilience Role");
        UUID jobId = UUID.fromString(published.get("id").toString());
        UUID cvId = insertPendingCv(insertCandidate(true), true);
        extractionRecorder.recordExtracted(cvId, new ExtractedCvResult("Java engineer resume", 20, 1, false));

        await().atMost(Duration.ofSeconds(5)).until(() -> fakeClient.callCount() >= 2);
        assertThat(published).containsEntry("status", "PUBLISHED");
        assertThat(jdbc.queryForObject(
                "SELECT extraction_status FROM candidate_cvs WHERE id = ?", String.class, cvId))
                .isEqualTo(CvExtractionStatus.EXTRACTED.name());
        assertThat(countEmbeddings("job_embeddings", "job_id", jobId)).isZero();
        assertThat(countEmbeddings("cv_embeddings", "cv_id", cvId)).isZero();
    }

    @Test
    void backfill_populatesMissingExtractedCvsAndPublishedJobs() {
        fakeClient.failWith((text, kind) -> {
            throw new EmbeddingUnavailableException("temporarily down");
        });
        Map<String, Object> published = createPublished(companyA.adminToken(), "Backfill Role");
        UUID jobId = UUID.fromString(published.get("id").toString());
        UUID cvId = insertExtractedCv(insertCandidate(true), true, "Java Spring Boot Engineer");
        await().atMost(Duration.ofSeconds(5)).until(() -> fakeClient.callCount() >= 1);
        assertThat(countEmbeddings("job_embeddings", "job_id", jobId)).isZero();

        fakeClient.reset();
        PendingEmbeddingBackfill backfill =
                new PendingEmbeddingBackfill(clientProvider, List.of(cvBackfill, jobBackfill), matchScoreRepository);
        backfill.run(new DefaultApplicationArguments());

        assertThat(countEmbeddings("job_embeddings", "job_id", jobId)).isOne();
        assertThat(countEmbeddings("cv_embeddings", "cv_id", cvId)).isOne();
    }

    private long countEmbeddings(String table, String column, UUID id) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE " + column + " = ?", Long.class, id);
    }

    private UUID insertCandidate(boolean inTalentPool) {
        String email = UUID.randomUUID() + "@example.com";
        return jdbc.queryForObject(
                "INSERT INTO candidates (email, password_hash, full_name, identity_card_number, address, "
                        + "contact_number, status, in_talent_pool) "
                        + "VALUES (?, 'hash', 'Candidate', '912345678V', 'Colombo', '0771234567', 'ACTIVE', ?) "
                        + "RETURNING id",
                UUID.class, email, inTalentPool);
    }

    private UUID insertPendingCv(UUID candidateId, boolean active) {
        return jdbc.queryForObject(
                "INSERT INTO candidate_cvs (candidate_id, file_name, storage_key, mime_type, file_size_bytes, "
                        + "file_hash_sha256, version, is_active, extraction_status) "
                        + "VALUES (?, 'cv.pdf', ?, 'application/pdf', 100, ?, 1, ?, 'PENDING') RETURNING id",
                UUID.class, candidateId, "k/" + UUID.randomUUID(),
                "a".repeat(64), active);
    }

    private UUID insertExtractedCv(UUID candidateId, boolean active, String text) {
        return jdbc.queryForObject(
                "INSERT INTO candidate_cvs (candidate_id, file_name, storage_key, mime_type, file_size_bytes, "
                        + "file_hash_sha256, version, is_active, extraction_status, extracted_text, text_extracted_at) "
                        + "VALUES (?, 'cv.pdf', ?, 'application/pdf', 100, ?, 1, ?, 'EXTRACTED', ?, now()) "
                        + "RETURNING id",
                UUID.class, candidateId, "k/" + UUID.randomUUID(),
                "b".repeat(64), active, text);
    }

    private void insertApplication(UUID jobId, UUID tenantId, UUID candidateId, UUID cvId) {
        jdbc.update("INSERT INTO applications (job_id, tenant_id, candidate_id, cv_id, status, review_status) "
                        + "VALUES (?, ?, ?, ?, 'APPLIED', 'PENDING_SCREENING')",
                jobId, tenantId, candidateId, cvId);
    }

    @TestConfiguration
    static class FakeEmbeddingConfig {

        @Bean
        @Primary
        FakeEmbeddingClient fakeEmbeddingClient() {
            return new FakeEmbeddingClient();
        }

        static class FakeEmbeddingClient implements EmbeddingClient {

            private final AtomicInteger calls = new AtomicInteger();
            private volatile BiFunction<String, EmbeddingKind, EmbeddingResult> handler =
                    FakeEmbeddingClient::defaultVector;

            void reset() {
                calls.set(0);
                handler = FakeEmbeddingClient::defaultVector;
            }

            void failWith(BiFunction<String, EmbeddingKind, EmbeddingResult> failingHandler) {
                this.handler = failingHandler;
            }

            int callCount() {
                return calls.get();
            }

            @Override
            public EmbeddingResult embed(String text, EmbeddingKind kind) {
                calls.incrementAndGet();
                return handler.apply(text, kind);
            }

            @Override
            public String configuredModelVersion() {
                return MODEL;
            }

            private static EmbeddingResult defaultVector(String text, EmbeddingKind kind) {
                float[] values = new float[DIMS];
                if (text.contains("Bakery") || text.contains("Pastry")) {
                    values[1] = 1.0f;
                } else {
                    values[0] = 1.0f;
                }
                return new EmbeddingResult(EmbeddingVector.of(values, DIMS), MODEL);
            }
        }
    }
}

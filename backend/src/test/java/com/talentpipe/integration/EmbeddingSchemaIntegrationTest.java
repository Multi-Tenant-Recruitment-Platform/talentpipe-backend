package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.talentpipe.ai.ContentHash;
import com.talentpipe.ai.EmbeddingResult;
import com.talentpipe.ai.EmbeddingVector;
import com.talentpipe.ai.Sha256ContentHasher;
import com.talentpipe.candidate.embedding.CvEmbeddingRepository;
import com.talentpipe.job.embedding.JobEmbeddingRepository;
import com.talentpipe.job.embedding.JobEmbeddingRepository.VacancyKey;
import com.talentpipe.matching.CvMatchSource;
import com.talentpipe.matching.PgVectorSimilarityRepository;
import com.talentpipe.matching.dto.CvJobMatchResponse;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Verifies Flyway V32 ({@code cv_embeddings}, {@code job_embeddings}), HNSW cosine math,
 * composite tenant foreign keys, cascades, RLS, and native pgvector comparison queries.
 */
class EmbeddingSchemaIntegrationTest extends AbstractIntegrationTest {

    private static final int DIMS = 768;
    private static final String MODEL = "gemini-embedding-001";
    private static final ContentHash HASH = Sha256ContentHasher.hash("canonical sample");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private CvEmbeddingRepository cvEmbeddings;

    @Autowired
    private JobEmbeddingRepository jobEmbeddings;

    @Autowired
    private PgVectorSimilarityRepository similarity;

    private UUID tenantA;
    private UUID tenantB;
    private UUID publishedJobA;
    private UUID publishedJobB;
    private UUID candidate;
    private UUID cv;

    @BeforeEach
    void seedCoreRows() {
        tenantA = insertTenant();
        tenantB = insertTenant();
        publishedJobA = insertVacancy(tenantA, "PUBLISHED");
        publishedJobB = insertVacancy(tenantB, "PUBLISHED");
        candidate = insertCandidate(true);
        cv = insertCv(candidate, true);
    }

    @Test
    void uniqueConstraintsAndChecks_enforceOneEmbeddingPerEntity() {
        EmbeddingResult unit0 = basisVector(0, MODEL);
        String vectorLiteral = unit0.vector().toPgVectorLiteral();
        String hashValue = HASH.value();
        cvEmbeddings.upsert(cv, HASH, unit0);
        jobEmbeddings.upsert(new VacancyKey(publishedJobA, tenantA), HASH, unit0);

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO cv_embeddings (cv_id, embedding, content_hash, model_version) "
                        + "VALUES (?, CAST(? AS vector), ?, ?)",
                cv, vectorLiteral, hashValue, MODEL))
                .isInstanceOf(DuplicateKeyException.class);

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO job_embeddings (job_id, tenant_id, embedding, content_hash, model_version) "
                        + "VALUES (?, ?, CAST(? AS vector), ?, ?)",
                publishedJobA, tenantA, vectorLiteral, hashValue, MODEL))
                .isInstanceOf(DuplicateKeyException.class);

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE cv_embeddings SET content_hash = 'NOT_HEX' WHERE cv_id = ?", cv))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_cv_embeddings_hash_hex");

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE job_embeddings SET model_version = '   ' WHERE job_id = ?", publishedJobA))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_job_embeddings_model_nonblank");
    }

    @Test
    void compositeForeignKeyAndCascade_preventCrossTenantRowsAndCleanUp() {
        EmbeddingResult unit0 = basisVector(0, MODEL);
        String vectorLiteral = unit0.vector().toPgVectorLiteral();
        String hashValue = HASH.value();

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO job_embeddings (job_id, tenant_id, embedding, content_hash, model_version) "
                        + "VALUES (?, ?, CAST(? AS vector), ?, ?)",
                publishedJobB, tenantA, vectorLiteral, hashValue, MODEL))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_job_embeddings_vacancy");

        cvEmbeddings.upsert(cv, HASH, unit0);
        jobEmbeddings.upsert(new VacancyKey(publishedJobA, tenantA), HASH, unit0);
        jdbc.update("DELETE FROM candidate_cvs WHERE id = ?", cv);
        jdbc.update("DELETE FROM job_vacancies WHERE id = ?", publishedJobA);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM cv_embeddings WHERE cv_id = ?", Long.class, cv))
                .isZero();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM job_embeddings WHERE job_id = ?", Long.class, publishedJobA)).isZero();
    }

    @Test
    void similarity_handlesIdenticalOrthogonalOppositeAndOtherCompanyCases() {
        jobEmbeddings.upsert(new VacancyKey(publishedJobA, tenantA), HASH, basisVector(0, MODEL));
        jobEmbeddings.upsert(new VacancyKey(publishedJobB, tenantB), HASH, basisVector(0, MODEL));

        UUID identicalCv = cv;
        UUID orthogonalCv = insertCv(insertCandidate(true), true);
        UUID oppositeCv = insertCv(insertCandidate(true), true);
        cvEmbeddings.upsert(identicalCv, HASH, basisVector(0, MODEL));
        cvEmbeddings.upsert(orthogonalCv, HASH, basisVector(1, MODEL));
        cvEmbeddings.upsert(oppositeCv, HASH, negativeBasisVector(0, MODEL));

        Optional<CvJobMatchResponse> identical = similarity.compareEligible(tenantA, publishedJobA, identicalCv);
        Optional<CvJobMatchResponse> orthogonal = similarity.compareEligible(tenantA, publishedJobA, orthogonalCv);
        Optional<CvJobMatchResponse> opposite = similarity.compareEligible(tenantA, publishedJobA, oppositeCv);
        Optional<CvJobMatchResponse> crossCompany = similarity.compareEligible(tenantA, publishedJobB, identicalCv);

        assertThat(identical).isPresent();
        assertThat(identical.orElseThrow().score()).isEqualTo(1.0);
        assertThat(identical.orElseThrow().source()).isEqualTo(CvMatchSource.TALENT_POOL);
        assertThat(orthogonal.orElseThrow().score()).isEqualTo(0.0);
        assertThat(opposite.orElseThrow().score()).isEqualTo(0.0);
        assertThat(crossCompany).isEmpty();

        List<CvJobMatchResponse> ranked = similarity.rankEligible(tenantA, publishedJobA, 10);
        assertThat(ranked).hasSize(3);
        assertThat(ranked.get(0).cvId()).isEqualTo(identicalCv);
    }

    @Test
    void similarity_excludesMismatchedModelVersionAndIneligiblePrivateCvs() {
        jobEmbeddings.upsert(new VacancyKey(publishedJobA, tenantA), HASH, basisVector(0, MODEL));
        UUID privateCv = insertCv(insertCandidate(false), true);
        UUID staleModelCv = insertCv(insertCandidate(true), true);
        cvEmbeddings.upsert(privateCv, HASH, basisVector(0, MODEL));
        cvEmbeddings.upsert(staleModelCv, HASH, basisVector(0, "older-model-v0"));

        assertThat(similarity.compareEligible(tenantA, publishedJobA, privateCv)).isEmpty();
        assertThat(similarity.compareEligible(tenantA, publishedJobA, staleModelCv)).isEmpty();
    }

    @Test
    void findApplicationScore_remainsReadableAfterJobCloses_butBlocksOtherTenant() {
        jobEmbeddings.upsert(new VacancyKey(publishedJobA, tenantA), HASH, basisVector(0, MODEL));
        cvEmbeddings.upsert(cv, HASH, basisVector(0, MODEL));
        jdbc.update("UPDATE job_vacancies SET status = 'CLOSED', closed_at = now() WHERE id = ?", publishedJobA);

        assertThat(similarity.findApplicationScore(tenantA, publishedJobA, cv))
                .get()
                .satisfies(score -> {
                    assertThat(score.rawScore()).isEqualTo(1.0);
                    assertThat(score.semanticMatch()).isEqualTo(100);
                    assertThat(score.finalScore()).isEqualTo(100);
                    assertThat(score.modelVersion()).isEqualTo(MODEL);
                    assertThat(score.scoredAt()).isNotNull();
                });
        assertThat(similarity.findApplicationScore(tenantB, publishedJobA, cv)).isEmpty();
    }

    @Test
    void rowLevelSecurity_isolatesJobEmbeddingsPerTenant() {
        jobEmbeddings.upsert(new VacancyKey(publishedJobA, tenantA), HASH, basisVector(0, MODEL));
        jobEmbeddings.upsert(new VacancyKey(publishedJobB, tenantB), HASH, basisVector(0, MODEL));

        String probe = "rls_embed_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("CREATE ROLE " + probe + " NOLOGIN");
        try {
            jdbc.execute("GRANT SELECT ON job_embeddings TO " + probe);
            Long visible = new TransactionTemplate(transactionManager).execute(status -> {
                jdbc.execute("SET LOCAL ROLE " + probe);
                jdbc.queryForObject("SELECT set_config('app.current_tenant', ?, true)", String.class,
                        tenantA.toString());
                return jdbc.queryForObject("SELECT count(*) FROM job_embeddings", Long.class);
            });
            assertThat(visible).isOne();
        } finally {
            jdbc.execute("DROP OWNED BY " + probe);
            jdbc.execute("DROP ROLE " + probe);
        }
    }

    private UUID insertTenant() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        return jdbc.queryForObject(
                "INSERT INTO tenants (name, subdomain, status) VALUES (?, ?, 'ACTIVE') RETURNING id",
                UUID.class, "Company " + suffix, "co-" + suffix);
    }

    private UUID insertVacancy(UUID tenantId, String status) {
        return jdbc.queryForObject(
                "INSERT INTO job_vacancies (tenant_id, status, title, published_at) "
                        + "VALUES (?, ?, 'Backend Engineer', now()) RETURNING id",
                UUID.class, tenantId, status);
    }

    private UUID insertCandidate(boolean inTalentPool) {
        String email = UUID.randomUUID() + "@example.com";
        return jdbc.queryForObject(
                "INSERT INTO candidates (email, password_hash, full_name, identity_card_number, address, "
                        + "contact_number, status, in_talent_pool) "
                        + "VALUES (?, 'hash', 'Test Candidate', '912345678V', 'Colombo', '0771234567', "
                        + "'ACTIVE', ?) RETURNING id",
                UUID.class, email, inTalentPool);
    }

    private UUID insertCv(UUID candidateId, boolean active) {
        return jdbc.queryForObject(
                "INSERT INTO candidate_cvs (candidate_id, file_name, storage_key, mime_type, file_size_bytes, "
                        + "file_hash_sha256, version, is_active, extraction_status, extracted_text, text_extracted_at) "
                        + "VALUES (?, 'cv.pdf', ?, 'application/pdf', 100, ?, 1, ?, 'EXTRACTED', 'Java dev', now()) "
                        + "RETURNING id",
                UUID.class, candidateId, "k/" + UUID.randomUUID(), HASH.value(), active);
    }

    private static EmbeddingResult basisVector(int index, String modelVersion) {
        float[] values = new float[DIMS];
        values[index] = 1.0f;
        return new EmbeddingResult(EmbeddingVector.of(values, DIMS), modelVersion);
    }

    private static EmbeddingResult negativeBasisVector(int index, String modelVersion) {
        float[] values = new float[DIMS];
        values[index] = -1.0f;
        return new EmbeddingResult(EmbeddingVector.of(values, DIMS), modelVersion);
    }
}

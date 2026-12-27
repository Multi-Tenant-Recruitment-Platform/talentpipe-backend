package com.talentpipe.job.embedding;

import com.talentpipe.ai.ContentHash;
import com.talentpipe.ai.EmbeddingResult;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Native SQL adapter managing tenant-scoped {@code job_embeddings}. Every read and write
 * explicitly binds {@code tenant_id} because Hibernate {@code @Filter} does not cover native SQL.
 */
@Repository
public class JobEmbeddingRepository {

    public record VacancyKey(UUID vacancyId, UUID tenantId) {
    }

    private static final String PARAM_JOB_ID = "jobId";
    private static final String PARAM_TENANT_ID = "tenantId";
    private static final String PARAM_HASH = "contentHash";
    private static final String PARAM_MODEL = "modelVersion";
    private static final String PARAM_EMBEDDING = "embedding";

    private static final String EXISTS_MATCHING_SQL = """
            SELECT EXISTS (
                SELECT 1
                FROM job_embeddings
                WHERE job_id = :jobId
                  AND tenant_id = :tenantId
                  AND content_hash = :contentHash
                  AND model_version = :modelVersion
            )
            """;

    private static final String UPSERT_SQL = """
            INSERT INTO job_embeddings (job_id, tenant_id, embedding, content_hash, model_version, updated_at)
            VALUES (:jobId, :tenantId, CAST(:embedding AS vector), :contentHash, :modelVersion, now())
            ON CONFLICT (job_id) DO UPDATE SET
                embedding = EXCLUDED.embedding,
                content_hash = EXCLUDED.content_hash,
                model_version = EXCLUDED.model_version,
                updated_at = now()
            WHERE job_embeddings.tenant_id = EXCLUDED.tenant_id
            """;

    private static final String MISSING_PUBLISHED_SQL = """
            SELECT v.id, v.tenant_id
            FROM job_vacancies v
            LEFT JOIN job_embeddings je
              ON je.job_id = v.id
             AND je.tenant_id = v.tenant_id
             AND je.model_version = :modelVersion
            WHERE v.status = 'PUBLISHED'
              AND je.id IS NULL
            ORDER BY v.published_at ASC, v.id ASC
            LIMIT :limit
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public JobEmbeddingRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean hasMatchingEmbedding(VacancyKey key, ContentHash contentHash, String modelVersion) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue(PARAM_JOB_ID, key.vacancyId())
                .addValue(PARAM_TENANT_ID, key.tenantId())
                .addValue(PARAM_HASH, contentHash.value())
                .addValue(PARAM_MODEL, modelVersion);
        return Boolean.TRUE.equals(jdbc.queryForObject(EXISTS_MATCHING_SQL, params, Boolean.class));
    }

    public void upsert(VacancyKey key, ContentHash contentHash, EmbeddingResult result) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue(PARAM_JOB_ID, key.vacancyId())
                .addValue(PARAM_TENANT_ID, key.tenantId())
                .addValue(PARAM_EMBEDDING, result.vector().toPgVectorLiteral())
                .addValue(PARAM_HASH, contentHash.value())
                .addValue(PARAM_MODEL, result.modelVersion());
        jdbc.update(UPSERT_SQL, params);
    }

    public List<VacancyKey> findPublishedJobsMissingEmbedding(String modelVersion, int limit) {
        Map<String, Object> params = Map.of(PARAM_MODEL, modelVersion, "limit", limit);
        return jdbc.query(MISSING_PUBLISHED_SQL, params, (rs, rowNum) ->
                new VacancyKey(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class)));
    }
}

package com.talentpipe.candidate.embedding;

import com.talentpipe.ai.ContentHash;
import com.talentpipe.ai.EmbeddingResult;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Native SQL adapter managing {@code cv_embeddings} so {@code vector(768)} stays out of JPA
 * entities and Hibernate schema validation remains unaffected.
 */
@Repository
public class CvEmbeddingRepository {

    private static final String PARAM_CV_ID = "cvId";
    private static final String PARAM_HASH = "contentHash";
    private static final String PARAM_MODEL = "modelVersion";
    private static final String PARAM_EMBEDDING = "embedding";

    private static final String EXISTS_MATCHING_SQL = """
            SELECT EXISTS (
                SELECT 1
                FROM cv_embeddings
                WHERE cv_id = :cvId
                  AND content_hash = :contentHash
                  AND model_version = :modelVersion
            )
            """;

    private static final String COPY_BY_HASH_SQL = """
            INSERT INTO cv_embeddings (cv_id, embedding, content_hash, model_version, updated_at)
            SELECT :cvId, source.embedding, source.content_hash, source.model_version, now()
            FROM cv_embeddings source
            WHERE source.content_hash = :contentHash
              AND source.model_version = :modelVersion
              AND source.cv_id <> :cvId
            LIMIT 1
            ON CONFLICT (cv_id) DO UPDATE SET
                embedding = EXCLUDED.embedding,
                content_hash = EXCLUDED.content_hash,
                model_version = EXCLUDED.model_version,
                updated_at = now()
            """;

    private static final String UPSERT_SQL = """
            INSERT INTO cv_embeddings (cv_id, embedding, content_hash, model_version, updated_at)
            VALUES (:cvId, CAST(:embedding AS vector), :contentHash, :modelVersion, now())
            ON CONFLICT (cv_id) DO UPDATE SET
                embedding = EXCLUDED.embedding,
                content_hash = EXCLUDED.content_hash,
                model_version = EXCLUDED.model_version,
                updated_at = now()
            """;

    private static final String MISSING_SQL = """
            SELECT cv.id
            FROM candidate_cvs cv
            LEFT JOIN cv_embeddings ce
              ON ce.cv_id = cv.id
             AND ce.model_version = :modelVersion
            WHERE cv.extraction_status = 'EXTRACTED'
              AND ce.id IS NULL
            ORDER BY cv.uploaded_at ASC, cv.id ASC
            LIMIT :limit
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public CvEmbeddingRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean hasMatchingEmbedding(UUID cvId, ContentHash contentHash, String modelVersion) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue(PARAM_CV_ID, cvId)
                .addValue(PARAM_HASH, contentHash.value())
                .addValue(PARAM_MODEL, modelVersion);
        return Boolean.TRUE.equals(jdbc.queryForObject(EXISTS_MATCHING_SQL, params, Boolean.class));
    }

    public boolean copyByContentHash(UUID cvId, ContentHash contentHash, String modelVersion) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue(PARAM_CV_ID, cvId)
                .addValue(PARAM_HASH, contentHash.value())
                .addValue(PARAM_MODEL, modelVersion);
        return jdbc.update(COPY_BY_HASH_SQL, params) > 0;
    }

    public void upsert(UUID cvId, ContentHash contentHash, EmbeddingResult result) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue(PARAM_CV_ID, cvId)
                .addValue(PARAM_EMBEDDING, result.vector().toPgVectorLiteral())
                .addValue(PARAM_HASH, contentHash.value())
                .addValue(PARAM_MODEL, result.modelVersion());
        jdbc.update(UPSERT_SQL, params);
    }

    public List<UUID> findCvIdsMissingEmbedding(String modelVersion, int limit) {
        Map<String, Object> params = Map.of(PARAM_MODEL, modelVersion, "limit", limit);
        return jdbc.queryForList(MISSING_SQL, params, UUID.class);
    }
}

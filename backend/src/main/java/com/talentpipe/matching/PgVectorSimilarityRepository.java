package com.talentpipe.matching;

import com.talentpipe.matching.dto.CvJobMatchResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Native SQL {@code pgvector} adapter computing clamped cosine similarity in {@code [0, 1]}.
 *
 * <p>Hibernate {@code @Filter} does not cover native SQL (ADR-14), so every query explicitly
 * binds {@code tenant_id}, requires {@code v.status = 'PUBLISHED'}, matches
 * {@code model_version}, and restricts CVs to job applicants or active Talent Pool members.</p>
 */
@Repository
public class PgVectorSimilarityRepository implements SimilarityQueryPort {

    private static final String ELIGIBLE_MATCHES_SELECT = """
            SELECT je.job_id,
                   ce.cv_id,
                   cv.candidate_id,
                   GREATEST(0.0, LEAST(1.0, 1.0 - (ce.embedding <=> je.embedding))) AS match_score,
                   je.model_version,
                   EXISTS (
                       SELECT 1 FROM applications a
                       WHERE a.job_id = je.job_id
                         AND a.tenant_id = je.tenant_id
                         AND a.cv_id = ce.cv_id
                   ) AS is_applicant,
                   (cv.is_active AND c.in_talent_pool) AS is_talent_pool
            FROM job_embeddings je
            JOIN job_vacancies v
              ON v.id = je.job_id
             AND v.tenant_id = je.tenant_id
            JOIN cv_embeddings ce
              ON ce.model_version = je.model_version
            JOIN candidate_cvs cv
              ON cv.id = ce.cv_id
            JOIN candidates c
              ON c.id = cv.candidate_id
            WHERE je.job_id = :jobId
              AND je.tenant_id = :tenantId
              AND v.status = 'PUBLISHED'
              AND (
                  EXISTS (
                      SELECT 1 FROM applications a
                      WHERE a.job_id = je.job_id
                        AND a.tenant_id = je.tenant_id
                        AND a.cv_id = ce.cv_id
                  )
                  OR (cv.is_active = true AND c.in_talent_pool = true AND c.status = 'ACTIVE')
              )
            """;

    private static final String COMPARE_ONE_SQL = ELIGIBLE_MATCHES_SELECT + "  AND ce.cv_id = :cvId\n";

    private static final String RANK_SQL = ELIGIBLE_MATCHES_SELECT + """
            ORDER BY ce.embedding <=> je.embedding ASC, ce.cv_id ASC
            LIMIT :limit
            """;

    private static final String APPLICATION_SCORE_SQL = """
            SELECT GREATEST(0.0, LEAST(1.0, 1.0 - (ce.embedding <=> je.embedding))) AS match_score,
                   je.model_version,
                   GREATEST(ce.updated_at, je.updated_at) AS scored_at
            FROM job_embeddings je
            JOIN cv_embeddings ce
              ON ce.model_version = je.model_version
            WHERE je.job_id = :jobId
              AND je.tenant_id = :tenantId
              AND ce.cv_id = :cvId
              AND EXISTS (
                  SELECT 1 FROM applications a
                  WHERE a.job_id = je.job_id
                    AND a.tenant_id = je.tenant_id
                    AND a.cv_id = ce.cv_id
              )
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public PgVectorSimilarityRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<CvJobMatchResponse> compareEligible(UUID tenantId, UUID jobId, UUID cvId) {
        MapSqlParameterSource params = baseParams(tenantId, jobId).addValue("cvId", cvId);
        List<CvJobMatchResponse> rows = jdbc.query(COMPARE_ONE_SQL, params, PgVectorSimilarityRepository::mapRow);
        return rows.stream().findFirst();
    }

    @Override
    public List<CvJobMatchResponse> rankEligible(UUID tenantId, UUID jobId, int limit) {
        MapSqlParameterSource params = baseParams(tenantId, jobId).addValue("limit", limit);
        return jdbc.query(RANK_SQL, params, PgVectorSimilarityRepository::mapRow);
    }

    @Override
    public Optional<ApplicationVectorScore> findApplicationScore(UUID tenantId, UUID jobId, UUID cvId) {
        MapSqlParameterSource params = baseParams(tenantId, jobId).addValue("cvId", cvId);
        List<ApplicationVectorScore> rows = jdbc.query(APPLICATION_SCORE_SQL, params, (rs, rowNum) ->
                new ApplicationVectorScore(
                        MatchScore.of(rs.getDouble("match_score")).value(),
                        rs.getString("model_version"),
                        rs.getTimestamp("scored_at").toInstant()));
        return rows.stream().findFirst();
    }

    private static MapSqlParameterSource baseParams(UUID tenantId, UUID jobId) {
        return new MapSqlParameterSource()
                .addValue("tenantId", tenantId)
                .addValue("jobId", jobId);
    }

    private static CvJobMatchResponse mapRow(ResultSet rs, int rowNum) throws SQLException {
        MatchScore score = MatchScore.of(rs.getDouble("match_score"));
        CvMatchSource source = CvMatchSource.fromFlags(
                rs.getBoolean("is_applicant"),
                rs.getBoolean("is_talent_pool"));
        return new CvJobMatchResponse(
                rs.getObject("job_id", UUID.class),
                rs.getObject("cv_id", UUID.class),
                rs.getObject("candidate_id", UUID.class),
                score.value(),
                rs.getString("model_version"),
                source);
    }
}

package com.talentpipe.matching;

import com.talentpipe.matching.dto.CvJobMatchResponse;
import com.talentpipe.matching.scoring.HybridMatchResult;
import com.talentpipe.matching.scoring.HybridMatchScorer;
import com.talentpipe.matching.scoring.JobSkillProfile;
import com.talentpipe.matching.scoring.PgVectorSimilaritySql;
import com.talentpipe.matching.scoring.SqlTextArrays;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Native SQL {@code pgvector} adapter computing clamped cosine similarity in {@code [0, 1]}
 * and applying {@link HybridMatchScorer} without exposing CV text or PII.
 *
 * <p>Hibernate {@code @Filter} does not cover native SQL (ADR-14), so every query explicitly
 * binds {@code tenant_id}, requires {@code v.status = 'PUBLISHED'}, matches
 * {@code model_version}, and restricts CVs to job applicants or active Talent Pool members.</p>
 */
@Repository
public class PgVectorSimilarityRepository implements SimilarityQueryPort {

    private static final int MIN_CANDIDATE_POOL = 500;
    private static final int CANDIDATE_OVERSAMPLE = 10;
    private static final String MODEL_VERSION = "model_version";
    private static final String MATCH_SCORE = "match_score";

    /*
     * Every statement is a compile-time constant joined with '+' (never String.format): nothing a
     * caller sends reaches the SQL text, and all values are bind parameters.
     */
    private static final String ELIGIBLE_MATCHES_SELECT = """
            SELECT je.job_id,
                   ce.cv_id,
                   cv.candidate_id,
            """ + PgVectorSimilaritySql.CLAMPED_COSINE_SCORE + """
             AS match_score,
                   je.model_version,
                   cv.extracted_text,
                   v.required_skills,
                   v.tools_and_technologies,
                   v.preferred_skills,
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
                  OR (cv.is_active = true AND c.in_talent_pool = true)
              )
            """;

    private static final String COMPARE_ONE_SQL = ELIGIBLE_MATCHES_SELECT + "  AND ce.cv_id = :cvId\n";

    private static final String RANK_SQL = ELIGIBLE_MATCHES_SELECT + """
            ORDER BY ce.embedding <=> je.embedding ASC, ce.cv_id ASC
            LIMIT :candidateLimit
            """;

    private static final String APPLICATION_SCORE_SQL = "SELECT "
            + PgVectorSimilaritySql.CLAMPED_COSINE_SCORE + """
             AS match_score,
                   je.model_version,
                   GREATEST(ce.updated_at, je.updated_at) AS scored_at,
                   cv.extracted_text,
                   v.required_skills,
                   v.tools_and_technologies,
                   v.preferred_skills
            FROM job_embeddings je
            JOIN job_vacancies v
              ON v.id = je.job_id
             AND v.tenant_id = je.tenant_id
            JOIN cv_embeddings ce
              ON ce.model_version = je.model_version
            JOIN candidate_cvs cv
              ON cv.id = ce.cv_id
            WHERE je.job_id = :jobId
              AND je.tenant_id = :tenantId
              AND ce.cv_id = :cvId
            """;

    private static final Comparator<CvJobMatchResponse> HYBRID_RANK = Comparator
            .comparingDouble(CvJobMatchResponse::score).reversed()
            .thenComparing(CvJobMatchResponse::cvId);

    private final NamedParameterJdbcTemplate jdbc;
    private final HybridMatchScorer hybridScorer;

    public PgVectorSimilarityRepository(NamedParameterJdbcTemplate jdbc, HybridMatchScorer hybridScorer) {
        this.jdbc = jdbc;
        this.hybridScorer = hybridScorer;
    }

    @Override
    public Optional<CvJobMatchResponse> compareEligible(UUID tenantId, UUID jobId, UUID cvId) {
        MapSqlParameterSource params = baseParams(tenantId, jobId).addValue("cvId", cvId);
        List<CvJobMatchResponse> rows = jdbc.query(COMPARE_ONE_SQL, params, this::mapRow);
        return rows.stream().findFirst();
    }

    @Override
    public List<CvJobMatchResponse> rankEligible(UUID tenantId, UUID jobId, int limit) {
        int candidateLimit = Math.max(limit * CANDIDATE_OVERSAMPLE, MIN_CANDIDATE_POOL);
        MapSqlParameterSource params = baseParams(tenantId, jobId).addValue("candidateLimit", candidateLimit);
        return jdbc.query(RANK_SQL, params, this::mapRow).stream()
                .sorted(HYBRID_RANK)
                .limit(limit)
                .toList();
    }

    @Override
    public Optional<ApplicationVectorScore> findApplicationScore(UUID tenantId, UUID jobId, UUID cvId) {
        MapSqlParameterSource params = baseParams(tenantId, jobId).addValue("cvId", cvId);
        List<ApplicationVectorScore> rows = jdbc.query(APPLICATION_SCORE_SQL, params, this::mapApplicationScore);
        return rows.stream().findFirst();
    }

    private ApplicationVectorScore mapApplicationScore(ResultSet rs, int rowNum) throws SQLException {
        String modelVersion = rs.getString(MODEL_VERSION);
        HybridMatchResult hybrid = evaluateRow(rs, modelVersion);
        return new ApplicationVectorScore(
                hybrid.finalScore(),
                hybrid.semanticMatch(),
                hybrid.rawSimilarity(),
                modelVersion,
                rs.getTimestamp("scored_at").toInstant(),
                hybrid.matchedSkills(),
                hybrid.missingSkills());
    }

    private CvJobMatchResponse mapRow(ResultSet rs, int rowNum) throws SQLException {
        String modelVersion = rs.getString(MODEL_VERSION);
        HybridMatchResult hybrid = evaluateRow(rs, modelVersion);
        CvMatchSource source = CvMatchSource.fromFlags(
                rs.getBoolean("is_applicant"),
                rs.getBoolean("is_talent_pool"));
        return new CvJobMatchResponse(
                rs.getObject("job_id", UUID.class),
                rs.getObject("cv_id", UUID.class),
                rs.getObject("candidate_id", UUID.class),
                hybrid.hybridScore(),
                hybrid.rawSimilarity(),
                modelVersion,
                source,
                hybrid.matchedSkills(),
                hybrid.missingSkills());
    }

    private HybridMatchResult evaluateRow(ResultSet rs, String modelVersion) throws SQLException {
        double rawScore = MatchScore.of(rs.getDouble(MATCH_SCORE)).value();
        JobSkillProfile jobSkills = new JobSkillProfile(
                SqlTextArrays.read(rs, "required_skills"),
                SqlTextArrays.read(rs, "tools_and_technologies"),
                SqlTextArrays.read(rs, "preferred_skills"));
        return hybridScorer.score(rawScore, modelVersion, rs.getString("extracted_text"), jobSkills);
    }

    private static MapSqlParameterSource baseParams(UUID tenantId, UUID jobId) {
        return new MapSqlParameterSource()
                .addValue("tenantId", tenantId)
                .addValue("jobId", jobId);
    }
}

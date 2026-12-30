package com.talentpipe.matching.scoring;

import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.support.SqlValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Native SQL repository storing precomputed hybrid scores in {@code application_match_scores}
 * so dashboard sorting and pagination run entirely inside PostgreSQL.
 *
 * <p>Hibernate {@code @Filter} does not cover native SQL (ADR-14), so every read and tenant-scoped
 * refresh explicitly binds {@code tenant_id}.</p>
 */
@Repository
public class ApplicationMatchScoreRepository {

    private static final String TENANT_ID = "tenantId";
    private static final String JOB_ID = "jobId";
    private static final String CV_ID = "cvId";
    private static final String APPLICATION_ID = "applicationId";
    private static final String MODEL_VERSION = "modelVersion";
    private static final String FORMULA_VERSION = "formulaVersion";
    private static final String MATCHED_SKILLS = "matchedSkills";
    private static final String MISSING_SKILLS = "missingSkills";

    private static final String SCORE_CANDIDATE_SELECT = """
            SELECT a.id AS application_id,
                   a.tenant_id,
                   a.job_id,
                   a.cv_id,
            """ + PgVectorSimilaritySql.CLAMPED_COSINE_SCORE + """
             AS raw_score,
                   je.model_version,
                   GREATEST(ce.updated_at, je.updated_at) AS scored_at,
                   cv.extracted_text,
                   v.required_skills,
                   v.tools_and_technologies,
                   v.preferred_skills
            FROM applications a
            JOIN job_vacancies v
              ON v.id = a.job_id
             AND v.tenant_id = a.tenant_id
            JOIN job_embeddings je
              ON je.job_id = a.job_id
             AND je.tenant_id = a.tenant_id
            JOIN cv_embeddings ce
              ON ce.cv_id = a.cv_id
             AND ce.model_version = je.model_version
            JOIN candidate_cvs cv
              ON cv.id = a.cv_id
            """;

    private static final String SELECT_BY_CV_SQL =
            SCORE_CANDIDATE_SELECT + "WHERE a.cv_id = :cvId\n";

    private static final String SELECT_BY_JOB_SQL =
            SCORE_CANDIDATE_SELECT + "WHERE a.tenant_id = :tenantId AND a.job_id = :jobId\n";

    private static final String SELECT_BY_APPLICATION_SQL =
            SCORE_CANDIDATE_SELECT + "WHERE a.tenant_id = :tenantId AND a.id = :applicationId\n";

    private static final String SELECT_MISSING_SQL = SCORE_CANDIDATE_SELECT + """
            LEFT JOIN application_match_scores ams ON ams.application_id = a.id
            WHERE ams.application_id IS NULL
               OR ams.model_version <> je.model_version
               OR ams.formula_version <> :formulaVersion
            ORDER BY a.id
            LIMIT :limit
            """;

    private static final String DELETE_STALE_BASE_SQL = """
            DELETE FROM application_match_scores ams
            WHERE NOT EXISTS (
                SELECT 1
                FROM job_embeddings je
                JOIN cv_embeddings ce
                  ON ce.cv_id = ams.cv_id
                 AND ce.model_version = je.model_version
                WHERE je.job_id = ams.job_id
                  AND je.tenant_id = ams.tenant_id
                  AND je.model_version = ams.model_version
            )
            """;

    private static final String DELETE_STALE_BY_CV_SQL =
            DELETE_STALE_BASE_SQL + "AND ams.cv_id = :cvId\n";

    private static final String DELETE_STALE_BY_JOB_SQL =
            DELETE_STALE_BASE_SQL + "AND ams.tenant_id = :tenantId AND ams.job_id = :jobId\n";

    private static final String DELETE_STALE_BY_APPLICATION_SQL =
            DELETE_STALE_BASE_SQL + "AND ams.tenant_id = :tenantId AND ams.application_id = :applicationId\n";

    private static final String UPSERT_SQL = """
            INSERT INTO application_match_scores (
                application_id, tenant_id, job_id, cv_id,
                final_score, semantic_match, raw_score, model_version, formula_version,
                matched_skills, missing_skills, scored_at, updated_at
            ) VALUES (
                :applicationId, :tenantId, :jobId, :cvId,
                :finalScore, :semanticMatch, :rawScore, :modelVersion, :formulaVersion,
                :matchedSkills, :missingSkills, :scoredAt, now()
            )
            ON CONFLICT (application_id) DO UPDATE SET
                final_score     = EXCLUDED.final_score,
                semantic_match  = EXCLUDED.semantic_match,
                raw_score       = EXCLUDED.raw_score,
                model_version   = EXCLUDED.model_version,
                formula_version = EXCLUDED.formula_version,
                matched_skills  = EXCLUDED.matched_skills,
                missing_skills  = EXCLUDED.missing_skills,
                scored_at       = EXCLUDED.scored_at,
                updated_at      = now()
            """;

    private static final String FIND_BY_APPLICATION_SQL = """
            SELECT application_id, final_score, semantic_match, raw_score,
                   model_version, matched_skills, missing_skills, scored_at
            FROM application_match_scores
            WHERE tenant_id = :tenantId AND application_id = :applicationId
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final HybridMatchScorer hybridScorer;
    private final ApplicationEventPublisher events;

    public ApplicationMatchScoreRepository(NamedParameterJdbcTemplate jdbc,
                                           HybridMatchScorer hybridScorer,
                                           ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.hybridScorer = hybridScorer;
        this.events = events;
    }

    @Transactional
    public int recomputeForCv(UUID cvId) {
        MapSqlParameterSource params = new MapSqlParameterSource(CV_ID, cvId);
        int updated = recompute(SELECT_BY_CV_SQL, params);
        jdbc.update(DELETE_STALE_BY_CV_SQL, params);
        return updated;
    }

    @Transactional
    public int recomputeForJob(UUID tenantId, UUID jobId) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue(TENANT_ID, tenantId)
                .addValue(JOB_ID, jobId);
        int updated = recompute(SELECT_BY_JOB_SQL, params);
        jdbc.update(DELETE_STALE_BY_JOB_SQL, params);
        return updated;
    }

    @Transactional
    public int recomputeForApplication(UUID tenantId, UUID applicationId) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue(TENANT_ID, tenantId)
                .addValue(APPLICATION_ID, applicationId);
        int updated = recompute(SELECT_BY_APPLICATION_SQL, params);
        jdbc.update(DELETE_STALE_BY_APPLICATION_SQL, params);
        return updated;
    }

    @Transactional
    public int recomputeMissing(int limit) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("limit", limit)
                .addValue(FORMULA_VERSION, hybridScorer.formulaVersion());
        return recompute(SELECT_MISSING_SQL, params);
    }

    @Transactional
    public int deleteStale() {
        return jdbc.update(DELETE_STALE_BASE_SQL, new MapSqlParameterSource());
    }

    public Optional<StoredApplicationScore> findByApplicationId(UUID tenantId, UUID applicationId) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue(TENANT_ID, tenantId)
                .addValue(APPLICATION_ID, applicationId);
        return jdbc.query(FIND_BY_APPLICATION_SQL, params, ApplicationMatchScoreRepository::mapStored)
                .stream()
                .findFirst();
    }

    private int recompute(String sql, MapSqlParameterSource params) {
        List<ScoreRow> rows = jdbc.query(sql, params, this::computeRow);
        if (rows.isEmpty()) {
            return 0;
        }
        List<SqlValue> arrays = new ArrayList<>(rows.size() * 2);
        try {
            SqlParameterSource[] batch = rows.stream()
                    .map(row -> toUpsertParams(row, arrays))
                    .toArray(SqlParameterSource[]::new);
            jdbc.batchUpdate(UPSERT_SQL, batch);
        } finally {
            arrays.forEach(SqlValue::cleanup);
        }
        rows.forEach(row -> events.publishEvent(
                new ApplicationMatchScoreUpdatedEvent(row.applicationId(), row.tenantId())));
        return rows.size();
    }

    private ScoreRow computeRow(ResultSet rs, int rowNum) throws SQLException {
        String modelVersion = rs.getString("model_version");
        double rawScore = rs.getDouble("raw_score");
        JobSkillProfile skills = new JobSkillProfile(
                SqlTextArrays.read(rs, "required_skills"),
                SqlTextArrays.read(rs, "tools_and_technologies"),
                SqlTextArrays.read(rs, "preferred_skills"));
        HybridMatchResult hybrid = hybridScorer.score(rawScore, modelVersion, rs.getString("extracted_text"), skills);
        return new ScoreRow(
                rs.getObject("application_id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getObject("job_id", UUID.class),
                rs.getObject("cv_id", UUID.class),
                hybrid,
                modelVersion,
                rs.getTimestamp("scored_at").toInstant());
    }

    private SqlParameterSource toUpsertParams(ScoreRow row, List<SqlValue> arrays) {
        SqlValue matched = textArray(row.hybrid().matchedSkills());
        SqlValue missing = textArray(row.hybrid().missingSkills());
        arrays.add(matched);
        arrays.add(missing);
        return new MapSqlParameterSource()
                .addValue(APPLICATION_ID, row.applicationId())
                .addValue(TENANT_ID, row.tenantId())
                .addValue(JOB_ID, row.jobId())
                .addValue(CV_ID, row.cvId())
                .addValue("finalScore", (short) row.hybrid().finalScore())
                .addValue("semanticMatch", (short) row.hybrid().semanticMatch())
                .addValue("rawScore", row.hybrid().rawSimilarity())
                .addValue(MODEL_VERSION, row.modelVersion())
                .addValue(FORMULA_VERSION, hybridScorer.formulaVersion())
                .addValue(MATCHED_SKILLS, matched)
                .addValue(MISSING_SKILLS, missing)
                .addValue("scoredAt", Timestamp.from(row.scoredAt()));
    }

    private static StoredApplicationScore mapStored(ResultSet rs, int rowNum) throws SQLException {
        return new StoredApplicationScore(
                rs.getObject("application_id", UUID.class),
                rs.getInt("final_score"),
                rs.getInt("semantic_match"),
                rs.getDouble("raw_score"),
                rs.getString("model_version"),
                SqlTextArrays.read(rs, "matched_skills"),
                SqlTextArrays.read(rs, "missing_skills"),
                rs.getTimestamp("scored_at").toInstant());
    }

    private static SqlValue textArray(List<String> values) {
        return new SqlValue() {
            private Array array;

            @Override
            public void setValue(PreparedStatement ps, int paramIndex) throws SQLException {
                array = ps.getConnection().createArrayOf("text", values.toArray(String[]::new));
                ps.setArray(paramIndex, array);
            }

            @Override
            public void cleanup() {
                if (array != null) {
                    try {
                        array.free();
                    } catch (SQLException ignored) {
                        // best-effort cleanup after statement execution
                    }
                }
            }
        };
    }

    private record ScoreRow(
            UUID applicationId,
            UUID tenantId,
            UUID jobId,
            UUID cvId,
            HybridMatchResult hybrid,
            String modelVersion,
            Instant scoredAt) {
    }
}

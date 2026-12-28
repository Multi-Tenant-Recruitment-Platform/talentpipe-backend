package com.talentpipe.application.service;

import com.talentpipe.application.dto.ApplicantCounts;
import com.talentpipe.application.dto.ApplicantPage;
import com.talentpipe.application.dto.ApplicantRow;
import com.talentpipe.application.dto.ApplicantSummary;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.entity.ScreeningBands;
import com.talentpipe.application.screening.BlindMode;
import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.job.dto.VacancyScreeningView;
import com.talentpipe.job.service.JobScreeningFacade;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.matching.scoring.HybridMatchResult;
import com.talentpipe.matching.scoring.HybridMatchScorer;
import com.talentpipe.matching.scoring.JobSkillProfile;
import com.talentpipe.matching.scoring.SqlTextArrays;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads a vacancy's applicants for the recruiter's dashboard.
 *
 * <p>The vacancy is loaded through {@link VacancyAccess} first, so a vacancy
 * the caller may not see — another company's, or one they do not work on
 * without {@code applications.view.all} — answers 404 like a missing one.
 * Every query then names the tenant again; nothing here trusts the id alone.</p>
 *
 * <p>Plain SQL rather than JPQL: the ranking needs a CASE over review status
 * and NULLS LAST, the blind-mode label a window function, and the whole page
 * is one query with its joins — no lookup per row.</p>
 *
 * <p>Default order: advanced (by screening or by a recruiter), then manual
 * review, then not yet screened, then rejected, then withdrawn; within each,
 * highest score first, unscored last; then earliest application, then id, so
 * paging never shuffles.</p>
 */
@Service
public class ApplicantQueryService {

    static final int MAX_PAGE_SIZE = 100;
    static final int MAX_QUERY_LENGTH = 100;

    private static final String TENANT_ID = "tenantId";
    private static final String JOB_ID = "jobId";

    /*
     * The SQL below is fixed text: the band, the search, the sort and its
     * direction are all bind parameters, so nothing a caller sends is ever
     * spliced into a statement. Each optional ORDER BY key is a CASE that is
     * NULL for every row unless its sort is the one asked for, so only that
     * key orders the page; the trailing created_at, id keys keep paging stable.
     */

    /** Every application of the vacancy, numbered in the order they arrived (the blind-mode label). */
    private static final String RANKED_FROM_WHERE = """
            WITH ranked AS (
                SELECT a.id, a.candidate_id, a.cv_id, a.created_at, a.review_status, a.current_stage_id,
                       row_number() OVER (ORDER BY a.created_at, a.id) AS seq
                FROM applications a
                WHERE a.tenant_id = :tenantId AND a.job_id = :jobId
            )
            %s
            FROM ranked r
            JOIN candidates c ON c.id = r.candidate_id
            JOIN job_vacancies v ON v.id = :jobId AND v.tenant_id = :tenantId
            LEFT JOIN candidate_cvs cv ON cv.id = r.cv_id
            LEFT JOIN job_embeddings je
              ON je.job_id = :jobId AND je.tenant_id = :tenantId
            LEFT JOIN cv_embeddings ce
              ON ce.cv_id = r.cv_id AND ce.model_version = je.model_version
            LEFT JOIN job_stages st ON st.id = r.current_stage_id AND st.tenant_id = :tenantId
            WHERE (:allBands OR r.review_status IN (:statuses))
              AND (CAST(:q AS text) IS NULL
                   OR lower(c.full_name) LIKE CAST(:q AS text) ESCAPE '\\'
                   OR lower(c.email) LIKE CAST(:q AS text) ESCAPE '\\')
            """;

    private static final String COUNT_SQL = RANKED_FROM_WHERE.formatted("SELECT count(*)");

    private static final String PAGE_SQL = RANKED_FROM_WHERE.formatted("""
            SELECT r.id, r.seq, r.created_at, r.review_status,
                   c.full_name, c.email,
                   CASE WHEN ce.id IS NOT NULL AND je.id IS NOT NULL
                        THEN GREATEST(0.0, LEAST(1.0, 1.0 - (ce.embedding <=> je.embedding))) END AS raw_similarity,
                   je.model_version,
                   cv.extracted_text,
                   v.required_skills,
                   v.tools_and_technologies,
                   v.preferred_skills,
                   st.id AS stage_id, st.name AS stage_name, st.stage_type""") + """
            ORDER BY
                CASE WHEN :sort = 'APPLIED_AT' AND :ascending THEN r.created_at END ASC,
                CASE WHEN :sort = 'APPLIED_AT' AND NOT :ascending THEN r.created_at END DESC,
                CASE WHEN :sort = 'APPLIED_AT' AND NOT :ascending THEN r.id END DESC,
                CASE WHEN :sort = 'NAME' AND :ascending AND :blind THEN r.seq END ASC,
                CASE WHEN :sort = 'NAME' AND NOT :ascending AND :blind THEN r.seq END DESC,
                CASE WHEN :sort = 'NAME' AND :ascending AND NOT :blind THEN lower(c.full_name) END ASC,
                CASE WHEN :sort = 'NAME' AND NOT :ascending AND NOT :blind THEN lower(c.full_name) END DESC,
                r.created_at ASC, r.id ASC
            LIMIT :limit OFFSET :offset
            """;

    private static final Comparator<ApplicantRow> STABLE_TIE_BREAKER = Comparator
            .comparing(ApplicantRow::appliedAt)
            .thenComparing(ApplicantRow::applicationId);

    private final JobScreeningFacade screeningFacade;
    private final NamedParameterJdbcTemplate jdbc;
    private final HybridMatchScorer hybridScorer;

    public ApplicantQueryService(JobScreeningFacade screeningFacade,
                                 NamedParameterJdbcTemplate jdbc,
                                 HybridMatchScorer hybridScorer) {
        this.screeningFacade = screeningFacade;
        this.jdbc = jdbc;
        this.hybridScorer = hybridScorer;
    }

    /** Which applicants to list. */
    public enum Band {
        ALL, AUTO_ADVANCED, MANUAL_REVIEW, PENDING, REJECTED, WITHDRAWN;

        static Band parse(String value) {
            if (value == null || value.isBlank()) {
                return ALL;
            }
            return switch (value.trim().toLowerCase(Locale.ROOT)) {
                case "all" -> ALL;
                case "auto", "auto_advanced", "advanced" -> AUTO_ADVANCED;
                case "manual", "manual_review" -> MANUAL_REVIEW;
                case "pending" -> PENDING;
                case "rejected" -> REJECTED;
                case "withdrawn" -> WITHDRAWN;
                default -> throw new InvalidRequestException(
                        "band must be one of all, auto, manual, pending, rejected, withdrawn");
            };
        }

        /** The review statuses this band lists; ALL lists every one. */
        List<String> statuses() {
            return switch (this) {
                case ALL -> Arrays.stream(ReviewStatus.values()).map(Enum::name).toList();
                case AUTO_ADVANCED -> List.of(ReviewStatus.AUTO_ADVANCED.name(),
                        ReviewStatus.ADVANCED_BY_RECRUITER.name());
                case MANUAL_REVIEW -> List.of(ReviewStatus.MANUAL_REVIEW.name());
                case PENDING -> List.of(ReviewStatus.PENDING_SCREENING.name());
                case REJECTED -> List.of(ReviewStatus.REJECTED.name());
                case WITHDRAWN -> List.of(ReviewStatus.WITHDRAWN.name());
            };
        }
    }

    /** How to order the list. */
    public enum SortBy {
        DEFAULT, SCORE, SEMANTIC_MATCH, APPLIED_AT, NAME;

        static SortBy parse(String value) {
            if (value == null || value.isBlank()) {
                return DEFAULT;
            }
            return switch (value.trim().toLowerCase(Locale.ROOT)) {
                case "default" -> DEFAULT;
                case "score" -> SCORE;
                case "semanticmatch", "semantic_match", "semantic" -> SEMANTIC_MATCH;
                case "appliedat", "applied_at", "applied" -> APPLIED_AT;
                case "name" -> NAME;
                default -> throw new InvalidRequestException(
                        "sort must be one of default, score, semanticMatch, appliedAt, name");
            };
        }

        boolean requiresHybridSort() {
            return this == DEFAULT || this == SCORE || this == SEMANTIC_MATCH;
        }
    }

    @Transactional(readOnly = true)
    @SuppressWarnings("java:S107") // one parameter per query-string option
    public ApplicantPage list(VacancyViewer viewer, UUID jobId, String band, String q, String sort,
                              String direction, int page, int size) {
        VacancyScreeningView vacancy = screeningFacade.requireReadableForApplications(viewer, jobId);
        Band filter = Band.parse(band);
        SortBy sortBy = SortBy.parse(sort);
        boolean ascending = parseDirection(direction, sortBy);
        boolean blind = vacancy.blindModeActive();
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        int safePage = Math.max(page, 0);

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue(TENANT_ID, viewer.tenantId())
                .addValue(JOB_ID, jobId)
                .addValue("allBands", filter == Band.ALL)
                .addValue("statuses", filter.statuses())
                // Searching by name or email would reveal who is behind a blind label.
                .addValue("q", blind ? null : likePattern(q), Types.VARCHAR);

        Long total = jdbc.queryForObject(COUNT_SQL, params, Long.class);
        long totalElements = total == null ? 0 : total;

        List<ApplicantRow> rows = fetchPageRows(params, sortBy, ascending, blind, safePage, safeSize);
        int totalPages = (int) ((totalElements + safeSize - 1) / safeSize);
        return new ApplicantPage(rows, safePage, safeSize, totalElements, totalPages,
                counts(viewer.tenantId(), jobId), thresholds(vacancy), blind,
                lastChangedAt(viewer.tenantId(), jobId));
    }

    private List<ApplicantRow> fetchPageRows(MapSqlParameterSource params, SortBy sortBy, boolean ascending,
                                             boolean blind, int safePage, int safeSize) {
        boolean hybridSort = sortBy.requiresHybridSort();
        params.addValue("sort", sortBy.name())
                .addValue("ascending", ascending)
                .addValue("blind", blind)
                .addValue("limit", hybridSort ? Integer.MAX_VALUE : safeSize)
                .addValue("offset", hybridSort ? 0L : (long) safePage * safeSize);
        List<ApplicantRow> rows = jdbc.query(PAGE_SQL, params, (rs, i) -> row(rs, blind));
        if (!hybridSort) {
            return rows;
        }
        return rows.stream()
                .sorted(rowComparator(sortBy, ascending))
                .skip((long) safePage * safeSize)
                .limit(safeSize)
                .toList();
    }

    private static Comparator<ApplicantRow> rowComparator(SortBy sortBy, boolean ascending) {
        Comparator<Integer> nullableInt = ascending
                ? Comparator.nullsLast(Comparator.naturalOrder())
                : Comparator.nullsLast(Comparator.reverseOrder());
        return switch (sortBy) {
            case DEFAULT -> Comparator.comparingInt(ApplicantQueryService::reviewGroupRank)
                    .thenComparing(ApplicantRow::score, Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(STABLE_TIE_BREAKER);
            case SCORE -> Comparator.comparing(ApplicantRow::score, nullableInt)
                    .thenComparing(STABLE_TIE_BREAKER);
            case SEMANTIC_MATCH -> Comparator.comparing(ApplicantRow::semanticMatch, nullableInt)
                    .thenComparing(STABLE_TIE_BREAKER);
            case APPLIED_AT, NAME -> STABLE_TIE_BREAKER;
        };
    }

    private static int reviewGroupRank(ApplicantRow row) {
        return switch (row.reviewStatus()) {
            case AUTO_ADVANCED, ADVANCED_BY_RECRUITER -> 0;
            case MANUAL_REVIEW -> 1;
            case PENDING_SCREENING -> 2;
            case REJECTED -> 3;
            case WITHDRAWN -> 4;
        };
    }

    @Transactional(readOnly = true)
    public ApplicantSummary summary(VacancyViewer viewer, UUID jobId) {
        screeningFacade.requireReadableForApplications(viewer, jobId);
        return new ApplicantSummary(counts(viewer.tenantId(), jobId), lastChangedAt(viewer.tenantId(), jobId));
    }

    // ----------------------------------------------------------------- parts

    private ApplicantCounts counts(UUID tenantId, UUID jobId) {
        Map<String, Object> row = jdbc.queryForMap("""
                SELECT count(*) AS all_count,
                       count(*) FILTER (WHERE review_status IN ('AUTO_ADVANCED', 'ADVANCED_BY_RECRUITER')) AS advanced,
                       count(*) FILTER (WHERE review_status = 'ADVANCED_BY_RECRUITER') AS by_recruiter,
                       count(*) FILTER (WHERE review_status = 'MANUAL_REVIEW') AS manual,
                       count(*) FILTER (WHERE review_status = 'PENDING_SCREENING') AS pending,
                       count(*) FILTER (WHERE review_status = 'REJECTED') AS rejected,
                       count(*) FILTER (WHERE review_status = 'WITHDRAWN') AS withdrawn
                FROM applications
                WHERE tenant_id = :tenantId AND job_id = :jobId
                """, scope(tenantId, jobId));
        return new ApplicantCounts(longOf(row, "all_count"), longOf(row, "advanced"), longOf(row, "by_recruiter"),
                longOf(row, "manual"), longOf(row, "pending"), longOf(row, "rejected"), longOf(row, "withdrawn"));
    }

    /** The latest change to any of the vacancy's applications, their histories, or their embeddings; null when empty. */
    private Instant lastChangedAt(UUID tenantId, UUID jobId) {
        Timestamp at = jdbc.queryForObject("""
                SELECT CASE WHEN EXISTS (
                    SELECT 1 FROM applications a
                    WHERE a.tenant_id = :tenantId AND a.job_id = :jobId)
                THEN greatest(
                    (SELECT max(a.updated_at) FROM applications a
                     WHERE a.tenant_id = :tenantId AND a.job_id = :jobId),
                    (SELECT max(je.updated_at) FROM job_embeddings je
                     WHERE je.tenant_id = :tenantId AND je.job_id = :jobId),
                    (SELECT max(ce.updated_at) FROM cv_embeddings ce
                     JOIN applications a ON a.cv_id = ce.cv_id
                     WHERE a.tenant_id = :tenantId AND a.job_id = :jobId),
                    (SELECT max(e.created_at) FROM application_stage_events e
                     JOIN applications a ON a.id = e.application_id
                     WHERE a.tenant_id = :tenantId AND a.job_id = :jobId))
                END
                """, scope(tenantId, jobId),
                Timestamp.class);
        return at == null ? null : at.toInstant();
    }

    /** Ascending unless asked otherwise — except score and applied date, newest and highest first. */
    private static boolean parseDirection(String direction, SortBy sortBy) {
        if (direction == null || direction.isBlank()) {
            return sortBy == SortBy.NAME || sortBy == SortBy.DEFAULT;
        }
        return switch (direction.trim().toLowerCase(Locale.ROOT)) {
            case "asc" -> true;
            case "desc" -> false;
            default -> throw new InvalidRequestException("direction must be asc or desc");
        };
    }

    private static MapSqlParameterSource scope(UUID tenantId, UUID jobId) {
        return new MapSqlParameterSource().addValue(TENANT_ID, tenantId).addValue(JOB_ID, jobId);
    }

    /** {@code %term%} with LIKE's own wildcards escaped, or null when there is nothing to search for. */
    static String likePattern(String q) {
        if (q == null || q.isBlank()) {
            return null;
        }
        String term = q.trim().toLowerCase(Locale.ROOT);
        if (term.length() > MAX_QUERY_LENGTH) {
            throw new InvalidRequestException("q must be at most " + MAX_QUERY_LENGTH + " characters");
        }
        return "%" + term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    private static ApplicantPage.Thresholds thresholds(VacancyScreeningView vacancy) {
        if (vacancy.autoThreshold() != null && vacancy.manualThreshold() != null) {
            return new ApplicantPage.Thresholds(vacancy.autoThreshold(), vacancy.manualThreshold(), true);
        }
        return new ApplicantPage.Thresholds(ScreeningBands.DEFAULT_AUTO, ScreeningBands.DEFAULT_MANUAL, false);
    }

    private ApplicantRow row(ResultSet rs, boolean blind) throws SQLException {
        UUID stageId = rs.getObject("stage_id", UUID.class);
        ApplicantRow.StageRef stage = stageId == null ? null
                : new ApplicantRow.StageRef(stageId, rs.getString("stage_name"), rs.getString("stage_type"));
        Object rawObj = rs.getObject("raw_similarity");
        Double rawSimilarity = rawObj instanceof Number num ? num.doubleValue() : null;
        boolean hidden = BlindMode.hidesIdentity(blind, rs.getString("stage_type"));
        HybridMatchResult hybrid = rawSimilarity == null ? null : scoreRow(rs, rawSimilarity);
        return new ApplicantRow(
                rs.getObject("id", UUID.class),
                hidden ? BlindMode.applicantLabel(rs.getLong("seq")) : rs.getString("full_name"),
                hidden ? null : rs.getString("email"),
                rs.getTimestamp("created_at").toInstant(),
                hybrid == null ? null : hybrid.finalScore(),
                hybrid == null ? null : hybrid.semanticMatch(),
                hybrid == null ? "PENDING" : "SCORED",
                ReviewStatus.valueOf(rs.getString("review_status")),
                hybrid == null ? List.of() : hybrid.matchedSkills(),
                hybrid == null ? List.of() : hybrid.missingSkills(),
                stage);
    }

    private HybridMatchResult scoreRow(ResultSet rs, double rawSimilarity) throws SQLException {
        JobSkillProfile jobSkills = new JobSkillProfile(
                SqlTextArrays.read(rs, "required_skills"),
                SqlTextArrays.read(rs, "tools_and_technologies"),
                SqlTextArrays.read(rs, "preferred_skills"));
        return hybridScorer.score(rawSimilarity, rs.getString("model_version"), rs.getString("extracted_text"),
                jobSkills);
    }

    private static long longOf(Map<String, Object> row, String column) {
        Object value = row.get(column);
        return value == null ? 0 : ((Number) value).longValue();
    }
}

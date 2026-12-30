package com.talentpipe.application.service;

import com.talentpipe.application.dto.ApplicantCounts;
import com.talentpipe.application.dto.ApplicantPage;
import com.talentpipe.application.dto.ApplicantRow;
import com.talentpipe.application.dto.ApplicantSummary;
import com.talentpipe.application.entity.ReviewStatus;
import com.talentpipe.application.entity.ScreeningBands;
import com.talentpipe.application.screening.BlindMode;
import com.talentpipe.candidate.dto.CvWarningResponse;
import com.talentpipe.candidate.entity.CvExtractionStatus;
import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.job.dto.VacancyScreeningView;
import com.talentpipe.job.service.JobScreeningFacade;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.matching.scoring.SqlTextArrays;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Arrays;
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
    private static final String RANKED = """
            WITH ranked AS (
                SELECT a.id, a.candidate_id, a.cv_id, a.created_at, a.review_status, a.current_stage_id,
                       row_number() OVER (ORDER BY a.created_at, a.id) AS seq
                FROM applications a
                WHERE a.tenant_id = :tenantId AND a.job_id = :jobId
            )
            """;

    /** Joins and filters shared by the count and the page; follows the SELECT list. */
    private static final String FROM_WHERE = """
            FROM ranked r
            JOIN candidates c ON c.id = r.candidate_id
            LEFT JOIN candidate_cvs cv ON cv.id = r.cv_id
            LEFT JOIN application_match_scores ams
              ON ams.application_id = r.id AND ams.tenant_id = :tenantId
            LEFT JOIN job_stages st ON st.id = r.current_stage_id AND st.tenant_id = :tenantId
            WHERE (:allBands OR r.review_status IN (:statuses))
              AND (CAST(:q AS text) IS NULL
                   OR lower(c.full_name) LIKE CAST(:q AS text) ESCAPE '\\'
                   OR lower(c.email) LIKE CAST(:q AS text) ESCAPE '\\')
            """;

    private static final String GUARDED_SCORE =
            " CASE WHEN cv.extraction_status IN ('EMPTY_OR_SCANNED', 'FAILED') THEN NULL ELSE ams.final_score END ";
    private static final String GUARDED_SEMANTIC =
            " CASE WHEN cv.extraction_status IN ('EMPTY_OR_SCANNED', 'FAILED') THEN NULL ELSE ams.semantic_match END ";

    // Only constants are joined with '+' (never String.format), so each statement is fixed text.
    private static final String COUNT_SQL = RANKED + "SELECT count(*)\n" + FROM_WHERE;

    private static final String PAGE_SQL = RANKED + """
            SELECT r.id, r.seq, r.created_at, r.review_status,
                   c.full_name, c.email,
                   cv.extraction_status AS cv_extraction_status,
                   CASE
                       WHEN cv.extraction_status IN ('EMPTY_OR_SCANNED', 'FAILED') THEN 'UNSUPPORTED_CV'
                       WHEN ams.application_id IS NOT NULL THEN 'SCORED'
                       ELSE 'PENDING'
                   END AS score_status,
                   """ + GUARDED_SCORE + " AS final_score,\n"
                   + GUARDED_SEMANTIC + " AS semantic_match,\n"
                   + """
                   CASE WHEN cv.extraction_status IN ('EMPTY_OR_SCANNED', 'FAILED') THEN NULL ELSE ams.matched_skills END AS matched_skills,
                   CASE WHEN cv.extraction_status IN ('EMPTY_OR_SCANNED', 'FAILED') THEN NULL ELSE ams.missing_skills END AS missing_skills,
                   st.id AS stage_id, st.name AS stage_name, st.stage_type
            """ + FROM_WHERE + """
            ORDER BY
                CASE WHEN :sort = 'DEFAULT' THEN
                    CASE r.review_status
                        WHEN 'AUTO_ADVANCED' THEN 0
                        WHEN 'ADVANCED_BY_RECRUITER' THEN 0
                        WHEN 'MANUAL_REVIEW' THEN 1
                        WHEN 'PENDING_SCREENING' THEN 2
                        WHEN 'AUTO_REJECTED' THEN 3
                        WHEN 'REJECTED' THEN 3
                        ELSE 4
                    END
                END ASC,
                CASE WHEN :sort = 'DEFAULT' THEN """ + GUARDED_SCORE + """
                END DESC NULLS LAST,
                CASE WHEN :sort = 'SCORE' AND :ascending THEN """ + GUARDED_SCORE + """
                END ASC NULLS LAST,
                CASE WHEN :sort = 'SCORE' AND NOT :ascending THEN """ + GUARDED_SCORE + """
                END DESC NULLS LAST,
                CASE WHEN :sort = 'SEMANTIC_MATCH' AND :ascending THEN """ + GUARDED_SEMANTIC + """
                END ASC NULLS LAST,
                CASE WHEN :sort = 'SEMANTIC_MATCH' AND NOT :ascending THEN """ + GUARDED_SEMANTIC + """
                END DESC NULLS LAST,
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

    private final JobScreeningFacade screeningFacade;
    private final NamedParameterJdbcTemplate jdbc;

    public ApplicantQueryService(JobScreeningFacade screeningFacade,
                                 NamedParameterJdbcTemplate jdbc) {
        this.screeningFacade = screeningFacade;
        this.jdbc = jdbc;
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
                case REJECTED -> List.of(ReviewStatus.AUTO_REJECTED.name(), ReviewStatus.REJECTED.name());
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

        params.addValue("sort", sortBy.name())
                .addValue("ascending", ascending)
                .addValue("blind", blind)
                .addValue("limit", safeSize)
                .addValue("offset", (long) safePage * safeSize);
        List<ApplicantRow> rows = jdbc.query(PAGE_SQL, params, (rs, i) -> row(rs, blind));
        int totalPages = (int) ((totalElements + safeSize - 1) / safeSize);
        return new ApplicantPage(rows, safePage, safeSize, totalElements, totalPages,
                counts(viewer.tenantId(), jobId), thresholds(vacancy), blind,
                lastChangedAt(viewer.tenantId(), jobId));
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
                       count(*) FILTER (WHERE review_status IN ('AUTO_REJECTED', 'REJECTED')) AS rejected,
                       count(*) FILTER (WHERE review_status = 'WITHDRAWN') AS withdrawn
                FROM applications
                WHERE tenant_id = :tenantId AND job_id = :jobId
                """, scope(tenantId, jobId));
        return new ApplicantCounts(longOf(row, "all_count"), longOf(row, "advanced"), longOf(row, "by_recruiter"),
                longOf(row, "manual"), longOf(row, "pending"), longOf(row, "rejected"), longOf(row, "withdrawn"));
    }

    /** The latest change to any of the vacancy's applications, their histories, or stored scores; null when empty. */
    private Instant lastChangedAt(UUID tenantId, UUID jobId) {
        Timestamp at = jdbc.queryForObject("""
                SELECT CASE WHEN EXISTS (
                    SELECT 1 FROM applications a
                    WHERE a.tenant_id = :tenantId AND a.job_id = :jobId)
                THEN greatest(
                    (SELECT max(a.updated_at) FROM applications a
                     WHERE a.tenant_id = :tenantId AND a.job_id = :jobId),
                    (SELECT max(ams.updated_at) FROM application_match_scores ams
                     WHERE ams.tenant_id = :tenantId AND ams.job_id = :jobId),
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

    private static ApplicantRow row(ResultSet rs, boolean blind) throws SQLException {
        UUID stageId = rs.getObject("stage_id", UUID.class);
        ApplicantRow.StageRef stage = stageId == null ? null
                : new ApplicantRow.StageRef(stageId, rs.getString("stage_name"), rs.getString("stage_type"));
        CvWarningResponse warning = CvWarningResponse.forRecruiter(parseCvStatus(rs.getString("cv_extraction_status")));
        boolean unsupported = warning != null;
        Integer score = unsupported ? null : intOrNull(rs.getObject("final_score"));
        Integer semanticMatch = unsupported ? null : intOrNull(rs.getObject("semantic_match"));
        String scoreStatus = resolveScoreStatus(unsupported, rs.getString("score_status"));
        List<String> matched = unsupported ? List.of() : SqlTextArrays.read(rs, "matched_skills");
        List<String> missing = unsupported ? List.of() : SqlTextArrays.read(rs, "missing_skills");
        boolean hidden = BlindMode.hidesIdentity(blind, rs.getString("stage_type"));
        return new ApplicantRow(
                rs.getObject("id", UUID.class),
                hidden ? BlindMode.applicantLabel(rs.getLong("seq")) : rs.getString("full_name"),
                hidden ? null : rs.getString("email"),
                rs.getTimestamp("created_at").toInstant(),
                score,
                semanticMatch,
                scoreStatus,
                ReviewStatus.valueOf(rs.getString("review_status")),
                matched,
                missing,
                stage,
                warning);
    }

    private static CvExtractionStatus parseCvStatus(String raw) {
        return raw == null ? null : CvExtractionStatus.valueOf(raw);
    }

    private static String resolveScoreStatus(boolean unsupported, String rawStatus) {
        if (unsupported) {
            return CvWarningResponse.UNSUPPORTED_CV_CODE;
        }
        return rawStatus == null ? "PENDING" : rawStatus;
    }

    private static Integer intOrNull(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }

    private static long longOf(Map<String, Object> row, String column) {
        Object value = row.get(column);
        return value == null ? 0 : ((Number) value).longValue();
    }
}

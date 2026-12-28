package com.talentpipe.analytics.service;

import com.talentpipe.analytics.dto.Overview;
import com.talentpipe.application.dto.ApplicantPage.Thresholds;
import com.talentpipe.application.dto.HistoryOrigin;
import com.talentpipe.application.entity.ScreeningBands;
import com.talentpipe.application.entity.StageEventType;
import com.talentpipe.application.screening.BlindMode;
import com.talentpipe.application.screening.MatchScoreSql;
import com.talentpipe.job.entity.VacancyStatus;
import com.talentpipe.job.service.JobVacancyService;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.pipeline.entity.StageType;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads the Overview page's figures: open jobs, applicants per stage, the best
 * matches still waiting for a decision, who is in interviews, and what
 * happened last.
 *
 * <p>Scope is the applicant list's. With {@code applications.view.all} the
 * figures cover the whole company, otherwise only the vacancies the caller
 * works on ({@code JobVacancyRepository.WORKS_ON}, in SQL here because every
 * query aggregates under it). Job counts follow {@code jobs.view.all} the same
 * way, so the caller passes one viewer for each.</p>
 *
 * <p>Fixed SQL: everything about the caller is a bind parameter. Names leave
 * this class only through {@link #person}, which applies blind mode.</p>
 */
@Service
public class OverviewService {

    static final int LIST_SIZE = 5;
    static final int ACTIVITY_SIZE = 8;

    /** The vacancies the caller may see applicants of; {@code blind} is the vacancy's or the company's switch. */
    private static final String VISIBLE = """
            WITH visible AS (
                SELECT v.id, v.title, v.status, v.auto_threshold, v.manual_threshold,
                       (v.blind_mode_enabled OR t.blind_screening_enabled) AS blind
                FROM job_vacancies v
                JOIN tenants t ON t.id = v.tenant_id
                WHERE v.tenant_id = :tenantId AND v.status IN ('PUBLISHED', 'CLOSED')
                  AND (:seesAll
                       OR v.created_by = :userId
                       OR v.assigned_recruiter_id = :userId
                       OR v.hiring_manager_id = :userId
                       OR EXISTS (SELECT 1 FROM job_vacancy_team_members m
                                  WHERE m.vacancy_id = v.id AND m.user_id = :userId)
                       OR EXISTS (SELECT 1 FROM job_stage_interviewers i
                                  WHERE i.job_id = v.id AND i.user_id = :userId))
            )
            """;

    /**
     * The columns {@link #person} reads. {@code seq} is the applicant's arrival
     * number in the vacancy, the same one the applicant list and the board use.
     */
    private static final String PERSON = """
            a.id AS application_id, v.id AS job_id, v.title, v.blind, c.full_name, st.stage_type,
            (SELECT count(*) FROM applications earlier
              WHERE earlier.job_id = a.job_id AND earlier.tenant_id = a.tenant_id
                AND (earlier.created_at, earlier.id) <= (a.created_at, a.id)) AS seq
            """;

    private static final String APPLICANTS = """
            FROM visible v
            JOIN applications a ON a.job_id = v.id AND a.tenant_id = :tenantId
            JOIN candidates c ON c.id = a.candidate_id
            LEFT JOIN job_stages st ON st.id = a.current_stage_id AND st.tenant_id = :tenantId
            """;

    /** One row per kind of stage; an application on no stage has only been received. */
    private static final String COUNTS_SQL = VISIBLE + """
            SELECT coalesce(st.stage_type, 'POST_APPLICATION') AS stage_type,
                   count(*) FILTER (WHERE a.review_status NOT IN ('REJECTED', 'WITHDRAWN')) AS active,
                   count(*) FILTER (WHERE a.review_status IN ('PENDING_SCREENING', 'MANUAL_REVIEW')) AS awaiting,
                   count(*) FILTER (WHERE a.review_status = 'REJECTED') AS rejected,
                   count(*) FILTER (WHERE a.review_status = 'WITHDRAWN') AS withdrawn
            """ + APPLICANTS + """
            WHERE v.status = 'PUBLISHED'
            GROUP BY 1
            """;

    private static final String TOP_SQL = VISIBLE + "SELECT " + PERSON + ", v.auto_threshold, v.manual_threshold, "
            + "a.created_at, " + MatchScoreSql.SCORE + " AS score\n" + APPLICANTS + """
            JOIN job_embeddings je ON je.job_id = v.id AND je.tenant_id = :tenantId
            JOIN cv_embeddings ce ON ce.cv_id = a.cv_id AND ce.model_version = je.model_version
            WHERE v.status = 'PUBLISHED' AND a.review_status IN ('PENDING_SCREENING', 'MANUAL_REVIEW')
            ORDER BY score DESC, a.created_at, a.id
            LIMIT :limit
            """;

    /** "Since" is the last move into the round, as on the pipeline board. */
    private static final String INTERVIEWS_SQL = VISIBLE + "SELECT " + PERSON + """
            , st.name AS stage_name,
            ARRAY(SELECT u.first_name || ' ' || u.last_name
                    FROM job_stage_interviewers i JOIN users u ON u.id = i.user_id
                   WHERE i.job_stage_id = st.id ORDER BY 1) AS interviewers,
            EXISTS (SELECT 1 FROM job_stage_interviewers i
                     WHERE i.job_stage_id = st.id AND i.user_id = :userId) AS yours,
            coalesce((SELECT max(e.created_at) FROM application_stage_events e
                       WHERE e.application_id = a.id AND e.to_stage_id = a.current_stage_id
                         AND e.from_stage_id IS DISTINCT FROM e.to_stage_id), a.created_at) AS since
            """ + APPLICANTS + """
            WHERE v.status = 'PUBLISHED' AND st.stage_type = 'INTERVIEW'
              AND a.review_status NOT IN ('REJECTED', 'WITHDRAWN')
            ORDER BY yours DESC, since, a.id
            LIMIT :limit
            """;

    /** The reason a recruiter typed stays on the application: it may name the person blind mode hides. */
    private static final String ACTIVITY_SQL = VISIBLE + "SELECT " + PERSON + """
            , e.id AS event_id, e.event_type, e.actor_user_id, e.created_at,
            e.metadata ->> 'status' AS to_status, entered.name AS to_stage,
            u.first_name || ' ' || u.last_name AS actor_name
            """ + APPLICANTS + """
            JOIN application_stage_events e ON e.application_id = a.id AND e.tenant_id = :tenantId
            LEFT JOIN job_stages entered ON entered.id = e.to_stage_id
                 AND e.from_stage_id IS DISTINCT FROM e.to_stage_id
            LEFT JOIN users u ON u.id = e.actor_user_id AND u.tenant_id = :tenantId
            ORDER BY e.created_at DESC, e.id DESC
            LIMIT :limit
            """;

    private final JobVacancyService vacancies;
    private final NamedParameterJdbcTemplate jdbc;

    public OverviewService(JobVacancyService vacancies, NamedParameterJdbcTemplate jdbc) {
        this.vacancies = vacancies;
        this.jdbc = jdbc;
    }

    /**
     * @param jobs       the caller, seeing every vacancy with {@code jobs.view.all}
     * @param applicants the same caller, seeing every applicant with {@code applications.view.all}
     */
    @Transactional(readOnly = true)
    public Overview get(VacancyViewer jobs, VacancyViewer applicants) {
        List<StageRow> rows = jdbc.query(COUNTS_SQL, params(applicants, 0), (rs, i) -> new StageRow(
                StageType.valueOf(rs.getString("stage_type")), rs.getLong("active"), rs.getLong("awaiting"),
                rs.getLong("rejected"), rs.getLong("withdrawn")));
        List<Overview.StageCount> stages = List.of(
                stage(rows, StageType.POST_APPLICATION), stage(rows, StageType.SCREENING),
                stage(rows, StageType.INTERVIEW), stage(rows, StageType.ONBOARD));

        return new Overview(
                new Overview.Scope(jobs.seesAllVacancies(), applicants.seesAllVacancies()),
                jobs(jobs),
                new Overview.Applicants(
                        rows.stream().mapToLong(StageRow::active).sum(),
                        rows.stream().mapToLong(StageRow::awaiting).sum(),
                        stage(rows, StageType.INTERVIEW).count(),
                        rows.stream().mapToLong(StageRow::rejected).sum(),
                        rows.stream().mapToLong(StageRow::withdrawn).sum()),
                stages,
                jdbc.query(TOP_SQL, params(applicants, LIST_SIZE), (rs, i) -> topCandidate(rs)),
                jdbc.query(INTERVIEWS_SQL, params(applicants, LIST_SIZE), (rs, i) -> interview(rs)),
                jdbc.query(ACTIVITY_SQL, params(applicants, ACTIVITY_SIZE), (rs, i) -> activity(rs)));
    }

    private record StageRow(StageType type, long active, long awaiting, long rejected, long withdrawn) {
    }

    private static Overview.StageCount stage(List<StageRow> rows, StageType type) {
        return new Overview.StageCount(type,
                rows.stream().filter(row -> row.type() == type).mapToLong(StageRow::active).sum());
    }

    private Overview.Jobs jobs(VacancyViewer viewer) {
        Map<VacancyStatus, Long> counts = vacancies.countByStatus(viewer);
        return new Overview.Jobs(counts.get(VacancyStatus.PUBLISHED), counts.get(VacancyStatus.DRAFT),
                counts.values().stream().mapToLong(Long::longValue).sum());
    }

    private static MapSqlParameterSource params(VacancyViewer viewer, int limit) {
        return new MapSqlParameterSource()
                .addValue("tenantId", viewer.tenantId())
                .addValue("userId", viewer.userId())
                .addValue("seesAll", viewer.seesAllVacancies())
                .addValue("limit", limit);
    }

    private static Overview.Person person(ResultSet rs) throws SQLException {
        boolean hidden = BlindMode.hidesIdentity(rs.getBoolean("blind"), rs.getString("stage_type"));
        return new Overview.Person(
                rs.getObject("application_id", UUID.class),
                rs.getObject("job_id", UUID.class),
                rs.getString("title"),
                hidden ? BlindMode.applicantLabel(rs.getLong("seq")) : rs.getString("full_name"),
                hidden);
    }

    private static Overview.TopCandidate topCandidate(ResultSet rs) throws SQLException {
        Integer auto = (Integer) rs.getObject("auto_threshold");
        Integer manual = (Integer) rs.getObject("manual_threshold");
        Thresholds thresholds = auto != null && manual != null
                ? new Thresholds(auto, manual, true)
                : new Thresholds(ScreeningBands.DEFAULT_AUTO, ScreeningBands.DEFAULT_MANUAL, false);
        return new Overview.TopCandidate(person(rs), rs.getInt("score"), thresholds,
                rs.getTimestamp("created_at").toInstant());
    }

    private static Overview.InterviewCandidate interview(ResultSet rs) throws SQLException {
        Array names = rs.getArray("interviewers");
        return new Overview.InterviewCandidate(person(rs), rs.getString("stage_name"),
                List.of((String[]) names.getArray()), rs.getBoolean("yours"), rs.getTimestamp("since").toInstant());
    }

    private static Overview.Activity activity(ResultSet rs) throws SQLException {
        StageEventType type = StageEventType.valueOf(rs.getString("event_type"));
        return new Overview.Activity(rs.getObject("event_id", UUID.class), person(rs), type,
                rs.getString("to_stage"), rs.getString("to_status"), rs.getString("actor_name"),
                HistoryOrigin.of(type, rs.getObject("actor_user_id", UUID.class)),
                rs.getTimestamp("created_at").toInstant());
    }
}

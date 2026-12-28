package com.talentpipe.notification.inapp.service;

import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.screening.BlindMode;
import com.talentpipe.common.dto.PageResponse;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.notification.inapp.dto.InAppNotificationResponse;
import com.talentpipe.notification.inapp.entity.InAppNotificationType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads one person's in-app notifications and marks them as read.
 *
 * <p>A company member sees a notification only while they could still open what
 * it is about: they see every applicant, work on the vacancy
 * ({@code JobVacancyRepository.WORKS_ON}, in SQL here), or are on that
 * interview's panel. The list and the unread count share that rule, so they
 * always agree.</p>
 *
 * <p>Fixed SQL: everything about the reader is a bind parameter. Names leave
 * this class only through {@link #applicantName}, which applies blind mode as
 * it is now, not as it was when the notification was saved.</p>
 */
@Service
public class InAppNotificationService {

    static final int MAX_PAGE_SIZE = 50;
    private static final int MAX_PAGE = 10_000;

    private static final String FROM = """
            FROM in_app_notifications n
            JOIN applications a ON a.id = n.application_id AND a.tenant_id = n.tenant_id
            JOIN job_vacancies v ON v.id = a.job_id AND v.tenant_id = n.tenant_id
            """;

    private static final String OF_MEMBER = FROM + """
            WHERE n.tenant_id = :tenantId AND n.recipient_user_id = :userId
              AND (:seesAll
                   OR n.type = 'INTERVIEW_PANEL_REMOVED'
                   OR v.created_by = :userId
                   OR v.assigned_recruiter_id = :userId
                   OR v.hiring_manager_id = :userId
                   OR EXISTS (SELECT 1 FROM job_vacancy_team_members m
                              WHERE m.vacancy_id = v.id AND m.user_id = :userId)
                   OR EXISTS (SELECT 1 FROM job_stage_interviewers s
                              WHERE s.job_id = v.id AND s.user_id = :userId)
                   OR EXISTS (SELECT 1 FROM interview_panel_members p
                              WHERE p.interview_id = n.interview_id AND p.user_id = :userId))
            """;

    private static final String OF_CANDIDATE = FROM + """
            WHERE n.recipient_candidate_id = :candidateId AND a.candidate_id = :candidateId
            """;

    private static final String UNREAD = " AND n.read_at IS NULL\n";

    /** The page is cut first, so the names and arrival numbers are worked out for its rows only. */
    private static final String PAGE_HEAD = """
            WITH page AS (
                SELECT n.*
            """;

    private static final String PAGE_TAIL = """
                ORDER BY n.created_at DESC, n.id DESC
                LIMIT :limit OFFSET :offset
            )
            SELECT n.id, n.type, n.created_at, n.read_at, n.application_id, n.application_status,
                   v.id AS job_id, v.title, t.name AS company_name, c.full_name,
                   (v.blind_mode_enabled OR t.blind_screening_enabled) AS blind, st.stage_type,
                   (SELECT count(*) FROM applications earlier
                     WHERE earlier.job_id = a.job_id AND earlier.tenant_id = a.tenant_id
                       AND (earlier.created_at, earlier.id) <= (a.created_at, a.id)) AS seq,
                   i.id AS interview_id, i.start_at, i.time_zone, r.name AS round_name
            FROM page n
            JOIN applications a ON a.id = n.application_id AND a.tenant_id = n.tenant_id
            JOIN job_vacancies v ON v.id = a.job_id AND v.tenant_id = n.tenant_id
            JOIN tenants t ON t.id = n.tenant_id
            JOIN candidates c ON c.id = a.candidate_id
            LEFT JOIN job_stages st ON st.id = a.current_stage_id AND st.tenant_id = n.tenant_id
            LEFT JOIN interviews i ON i.id = n.interview_id AND i.tenant_id = n.tenant_id
            LEFT JOIN job_stages r ON r.id = i.job_stage_id AND r.tenant_id = n.tenant_id
            ORDER BY n.created_at DESC, n.id DESC
            """;

    private static final String MARK_READ = "UPDATE in_app_notifications SET read_at = :now WHERE read_at IS NULL AND ";
    private static final String RECEIVED_BY_MEMBER = "tenant_id = :tenantId AND recipient_user_id = :userId";
    private static final String RECEIVED_BY_CANDIDATE = "recipient_candidate_id = :candidateId";

    /** Every query, worked out once per kind of reader: only constants are joined, nothing at run time. */
    private record Queries(String page, String unreadPage, String count, String unreadCount,
                           String markRead, String exists, String markAllRead) {
    }

    private static final Queries MEMBER_QUERIES = new Queries(
            PAGE_HEAD + OF_MEMBER + PAGE_TAIL,
            PAGE_HEAD + OF_MEMBER + UNREAD + PAGE_TAIL,
            "SELECT count(*) " + OF_MEMBER,
            "SELECT count(*) " + OF_MEMBER + UNREAD,
            MARK_READ + "id = :id AND " + RECEIVED_BY_MEMBER,
            "SELECT EXISTS (SELECT 1 FROM in_app_notifications WHERE id = :id AND " + RECEIVED_BY_MEMBER + ")",
            MARK_READ + RECEIVED_BY_MEMBER);

    private static final Queries CANDIDATE_QUERIES = new Queries(
            PAGE_HEAD + OF_CANDIDATE + PAGE_TAIL,
            PAGE_HEAD + OF_CANDIDATE + UNREAD + PAGE_TAIL,
            "SELECT count(*) " + OF_CANDIDATE,
            "SELECT count(*) " + OF_CANDIDATE + UNREAD,
            MARK_READ + "id = :id AND " + RECEIVED_BY_CANDIDATE,
            "SELECT EXISTS (SELECT 1 FROM in_app_notifications WHERE id = :id AND " + RECEIVED_BY_CANDIDATE + ")",
            MARK_READ + RECEIVED_BY_CANDIDATE);

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public InAppNotificationService(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Newest first. Out-of-range paging is clamped to the nearest sensible page. */
    @Transactional(readOnly = true)
    public PageResponse<InAppNotificationResponse> list(NotificationReader reader, int page, int size,
                                                        boolean unreadOnly) {
        int safePage = Math.min(Math.max(page, 0), MAX_PAGE);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        Queries queries = queriesFor(reader);
        MapSqlParameterSource params = params(reader)
                .addValue("limit", safeSize)
                .addValue("offset", (long) safePage * safeSize);
        long total = count(unreadOnly ? queries.unreadCount() : queries.count(), params);
        List<InAppNotificationResponse> content = jdbc.query(unreadOnly ? queries.unreadPage() : queries.page(), params,
                (rs, i) -> toResponse(rs, reader.isCandidate()));
        return new PageResponse<>(content, safePage, safeSize, total, (int) ((total + safeSize - 1) / safeSize));
    }

    @Transactional(readOnly = true)
    public long unreadCount(NotificationReader reader) {
        return count(queriesFor(reader).unreadCount(), params(reader));
    }

    /**
     * Marks one as read; one already read stays as it is.
     *
     * @throws ResourceNotFoundException (404) missing, or someone else's
     */
    @Transactional
    public void markRead(NotificationReader reader, UUID notificationId) {
        MapSqlParameterSource params = params(reader).addValue("id", notificationId);
        Queries queries = queriesFor(reader);
        if (jdbc.update(queries.markRead(), params) == 0
                && !Boolean.TRUE.equals(jdbc.queryForObject(queries.exists(), params, Boolean.class))) {
            throw new ResourceNotFoundException("Notification not found");
        }
    }

    @Transactional
    public void markAllRead(NotificationReader reader) {
        jdbc.update(queriesFor(reader).markAllRead(), params(reader));
    }

    // ----------------------------------------------------------------- parts

    private long count(String sql, MapSqlParameterSource params) {
        Long count = jdbc.queryForObject(sql, params, Long.class);
        return count == null ? 0 : count;
    }

    private static Queries queriesFor(NotificationReader reader) {
        return reader.isCandidate() ? CANDIDATE_QUERIES : MEMBER_QUERIES;
    }

    private MapSqlParameterSource params(NotificationReader reader) {
        return new MapSqlParameterSource("now", Timestamp.from(clock.instant()))
                .addValue("tenantId", reader.tenantId())
                .addValue("userId", reader.userId())
                .addValue("seesAll", reader.seesAllApplicants())
                .addValue("candidateId", reader.candidateId());
    }

    private static InAppNotificationResponse toResponse(ResultSet rs, boolean forCandidate) throws SQLException {
        InAppNotificationType type = InAppNotificationType.valueOf(rs.getString("type"));
        String status = rs.getString("application_status");
        UUID interviewId = rs.getObject("interview_id", UUID.class);
        return new InAppNotificationResponse(
                rs.getObject("id", UUID.class),
                type,
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("read_at") != null,
                rs.getObject("application_id", UUID.class),
                rs.getObject("job_id", UUID.class),
                rs.getString("title"),
                forCandidate ? rs.getString("company_name") : null,
                forCandidate ? null : applicantName(rs, type),
                status == null ? null : ApplicationStatus.valueOf(status),
                interviewId == null ? null : new InAppNotificationResponse.Interview(interviewId,
                        rs.getString("round_name"), rs.getTimestamp("start_at").toInstant(),
                        rs.getString("time_zone")));
    }

    /** Someone taken off an interview may no longer see its applicant at all, so they get no name. */
    private static String applicantName(ResultSet rs, InAppNotificationType type) throws SQLException {
        if (type == InAppNotificationType.INTERVIEW_PANEL_REMOVED) {
            return null;
        }
        return BlindMode.hidesIdentity(rs.getBoolean("blind"), rs.getString("stage_type"))
                ? BlindMode.applicantLabel(rs.getLong("seq"))
                : rs.getString("full_name");
    }
}

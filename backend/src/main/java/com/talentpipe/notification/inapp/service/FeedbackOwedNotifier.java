package com.talentpipe.notification.inapp.service;

import com.talentpipe.security.Permission;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Asks interviewers for feedback once their interview is over. Nothing happens
 * in the system when an interview ends, so {@link FeedbackOwedSchedule} looks
 * for it.
 *
 * <p>Safe to run on several servers at once, and next to someone changing the
 * interview. Each interview is locked first and skipped when it is already
 * locked: by another server, a reschedule or a feedback submission. The insert
 * is a second statement, so it sees what was committed before the lock.</p>
 */
@Service
public class FeedbackOwedNotifier {

    /** Interviews that ended longer ago than this are left alone, so the first run asks about nothing ancient. */
    static final Duration LOOK_BACK = Duration.ofDays(30);

    /** The rest wait for the next run. */
    private static final int BATCH = 200;

    /**
     * An interviewer who has given no feedback and was not asked yet. Someone whose role may not submit
     * feedback is not asked for it, and nobody is asked about a candidate who is out.
     */
    private static final String OWED = """
            FROM interviews i
            JOIN applications a ON a.id = i.application_id AND a.tenant_id = i.tenant_id
            JOIN interview_panel_members p ON p.interview_id = i.id AND p.tenant_id = i.tenant_id
            JOIN users u ON u.id = p.user_id AND u.tenant_id = i.tenant_id AND u.status = 'ACTIVE'
            JOIN tenant_roles r ON r.id = u.tenant_role_id AND r.tenant_id = u.tenant_id
            WHERE i.status <> 'CANCELLED' AND i.result_outcome IS NULL
              AND i.end_at <= :now AND i.end_at > :since
              AND (r.system_key = 'OWNER' OR EXISTS (SELECT 1 FROM tenant_role_permissions rp
                              WHERE rp.role_id = r.id AND rp.permission = :conductPermission))
              AND a.review_status NOT IN ('REJECTED', 'WITHDRAWN')
              AND NOT EXISTS (SELECT 1 FROM interview_feedback f
                              WHERE f.interview_id = i.id AND f.interviewer_user_id = p.user_id)
              AND NOT EXISTS (SELECT 1 FROM in_app_notifications n
                              WHERE n.interview_id = i.id AND n.recipient_user_id = p.user_id
                                AND n.type = 'FEEDBACK_OWED')
            """;

    // Joined with + rather than formatted, so each query stays a compile-time constant.
    private static final String LOCK_SQL = """
            SELECT locked.id FROM interviews locked
            WHERE locked.id IN (SELECT i.id
            """ + OWED + """
            )
            ORDER BY locked.end_at, locked.id
            LIMIT :batch
            FOR SHARE SKIP LOCKED
            """;

    private static final String INSERT_SQL = """
            INSERT INTO in_app_notifications (tenant_id, recipient_user_id, type, application_id, interview_id, created_at)
            SELECT i.tenant_id, p.user_id, 'FEEDBACK_OWED', i.application_id, i.id, :now
            """ + OWED + """
              AND i.id IN (:interviewIds)
            ON CONFLICT DO NOTHING
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public FeedbackOwedNotifier(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** @return how many people were asked */
    @Transactional
    public int notifyOwed() {
        Instant now = clock.instant();
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("now", Timestamp.from(now))
                .addValue("since", Timestamp.from(now.minus(LOOK_BACK)))
                .addValue("batch", BATCH)
                .addValue("conductPermission", Permission.Keys.INTERVIEWS_CONDUCT);
        List<UUID> interviewIds = jdbc.queryForList(LOCK_SQL, params, UUID.class);
        return interviewIds.isEmpty() ? 0 : jdbc.update(INSERT_SQL, params.addValue("interviewIds", interviewIds));
    }
}

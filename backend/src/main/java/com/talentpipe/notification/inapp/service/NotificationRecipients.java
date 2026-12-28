package com.talentpipe.notification.inapp.service;

import com.talentpipe.auth.service.UserDirectoryService;
import com.talentpipe.security.Permission;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/** Which active company members hear about something. */
@Component
class NotificationRecipients {

    private static final String TEAM_SQL = """
            SELECT person.id
            FROM job_vacancies v
            CROSS JOIN LATERAL (
                SELECT unnest(ARRAY[v.created_by, v.assigned_recruiter_id, v.hiring_manager_id]) AS id
                UNION
                SELECT m.user_id FROM job_vacancy_team_members m WHERE m.vacancy_id = v.id) person
            WHERE v.id = :jobId AND v.tenant_id = :tenantId AND person.id IS NOT NULL
            """;

    private static final String UPCOMING_PANEL_SQL = """
            SELECT DISTINCT p.user_id
            FROM interviews i
            JOIN interview_panel_members p ON p.interview_id = i.id AND p.tenant_id = i.tenant_id
            WHERE i.application_id = :applicationId AND i.tenant_id = :tenantId
              AND i.status <> 'CANCELLED' AND i.end_at > :now
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final UserDirectoryService people;

    NotificationRecipients(NamedParameterJdbcTemplate jdbc, UserDirectoryService people) {
        this.jdbc = jdbc;
        this.people = people;
    }

    /**
     * The people the vacancy belongs to: its creator, recruiter, hiring
     * manager and hiring team. Interviewers are not among them. If all of them
     * have left, everyone who sees every applicant, so nobody's application
     * goes unnoticed.
     */
    Set<UUID> vacancyTeam(UUID tenantId, UUID jobId) {
        List<UUID> team = jdbc.queryForList(TEAM_SQL, new MapSqlParameterSource()
                .addValue("tenantId", tenantId)
                .addValue("jobId", jobId), UUID.class);
        Set<UUID> active = people.activeStaffAmong(tenantId, team);
        return active.isEmpty() ? people.activeStaffHolding(tenantId, Permission.APPLICATIONS_VIEW_ALL) : active;
    }

    /** The interviewers this applicant was still to meet. */
    Set<UUID> upcomingInterviewers(UUID tenantId, UUID applicationId, Instant now) {
        return people.activeStaffAmong(tenantId, jdbc.queryForList(UPCOMING_PANEL_SQL, new MapSqlParameterSource()
                .addValue("tenantId", tenantId)
                .addValue("applicationId", applicationId)
                .addValue("now", Timestamp.from(now)), UUID.class));
    }

    Set<UUID> active(UUID tenantId, Collection<UUID> userIds) {
        return people.activeStaffAmong(tenantId, userIds);
    }
}

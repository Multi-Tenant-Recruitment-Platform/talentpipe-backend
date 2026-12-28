-- ---------------------------------------------------------------------------
-- V38: In-app notifications (S9-FS3.1).
--
-- What the bell and the notifications page show: one row per person per event.
-- Not to be confused with "notifications" (V7), the delivery log of emails.
--
-- A row says what happened and to which application or interview, never who the
-- applicant is or what the text says. Names, job titles and interview times are
-- read when the list is, so blind hiring always follows the current rule.
-- ---------------------------------------------------------------------------

CREATE TABLE in_app_notifications (
    id                     UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    -- The company the event happened in, for candidates too.
    tenant_id              UUID        NOT NULL REFERENCES tenants (id) ON DELETE CASCADE,
    recipient_user_id      UUID,
    recipient_candidate_id UUID        REFERENCES candidates (id) ON DELETE CASCADE,
    type                   VARCHAR(40) NOT NULL
                           CONSTRAINT chk_in_app_notifications_type CHECK (type IN (
                               'NEW_APPLICATION', 'APPLICATION_WITHDRAWN', 'APPLICATION_STATUS_CHANGED',
                               'INTERVIEW_SCHEDULED', 'INTERVIEW_RESCHEDULED', 'INTERVIEW_CANCELLED',
                               'INTERVIEW_PANEL_REMOVED', 'FEEDBACK_OWED')),
    application_id         UUID        NOT NULL,
    interview_id           UUID,
    -- The status a candidate was told about; it may have changed again since.
    application_status     VARCHAR(20),
    read_at                TIMESTAMPTZ,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),

    -- A company member or a candidate, never both.
    CONSTRAINT chk_in_app_notifications_recipient
        CHECK (num_nonnulls(recipient_user_id, recipient_candidate_id) = 1),
    CONSTRAINT chk_in_app_notifications_interview
        CHECK ((interview_id IS NOT NULL) = (type LIKE 'INTERVIEW%' OR type = 'FEEDBACK_OWED')),
    CONSTRAINT chk_in_app_notifications_status
        CHECK ((application_status IS NOT NULL) = (type = 'APPLICATION_STATUS_CHANGED')),

    -- The recipient, the application and the interview belong to the same company.
    CONSTRAINT fk_in_app_notifications_user FOREIGN KEY (recipient_user_id, tenant_id)
        REFERENCES users (id, tenant_id) ON DELETE CASCADE,
    CONSTRAINT fk_in_app_notifications_application FOREIGN KEY (application_id, tenant_id)
        REFERENCES applications (id, tenant_id) ON DELETE CASCADE,
    CONSTRAINT fk_in_app_notifications_interview FOREIGN KEY (interview_id, tenant_id)
        REFERENCES interviews (id, tenant_id) ON DELETE CASCADE
);

-- Each inbox newest first, and its unread rows, which the bell counts often.
CREATE INDEX idx_in_app_notifications_user
    ON in_app_notifications (recipient_user_id, created_at DESC, id DESC) WHERE recipient_user_id IS NOT NULL;
CREATE INDEX idx_in_app_notifications_user_unread
    ON in_app_notifications (recipient_user_id) WHERE recipient_user_id IS NOT NULL AND read_at IS NULL;
CREATE INDEX idx_in_app_notifications_candidate
    ON in_app_notifications (recipient_candidate_id, created_at DESC, id DESC) WHERE recipient_candidate_id IS NOT NULL;
CREATE INDEX idx_in_app_notifications_candidate_unread
    ON in_app_notifications (recipient_candidate_id) WHERE recipient_candidate_id IS NOT NULL AND read_at IS NULL;

-- For the cascades above.
CREATE INDEX idx_in_app_notifications_application ON in_app_notifications (application_id);
CREATE INDEX idx_in_app_notifications_interview ON in_app_notifications (interview_id) WHERE interview_id IS NOT NULL;

-- Feedback is asked for once per person per interview, however many servers look for it.
CREATE UNIQUE INDEX uq_in_app_notifications_feedback_owed
    ON in_app_notifications (interview_id, recipient_user_id) WHERE type = 'FEEDBACK_OWED';

-- Finds the interviews that have just ended.
CREATE INDEX idx_interviews_awaiting_feedback
    ON interviews (end_at) WHERE status <> 'CANCELLED' AND result_outcome IS NULL;

-- ---------------------------------------------------- Row-Level Security
--
-- Same policy as interviews (V36).
ALTER TABLE in_app_notifications ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation_in_app_notifications ON in_app_notifications
    FOR ALL
    USING (
        current_setting('app.current_tenant', true) IS NULL
        OR current_setting('app.current_tenant', true) = ''
        OR tenant_id = current_setting('app.current_tenant', true)::uuid
    )
    WITH CHECK (
        current_setting('app.current_tenant', true) IS NULL
        OR current_setting('app.current_tenant', true) = ''
        OR tenant_id = current_setting('app.current_tenant', true)::uuid
    );

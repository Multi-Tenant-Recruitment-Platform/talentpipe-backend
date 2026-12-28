-- ---------------------------------------------------------------------------
-- V36: Interview scheduling (S9-FS1.1).
--
-- A candidate in an interview stage can have one or more interviews booked
-- against one of the vacancy's interview rounds. Each booking carries its own
-- start/end instants (stored in UTC), the time zone it was entered in, where
-- it happens (an address or an online link), and the panel members chosen from
-- that round's configured panel (V25).
--
-- Every change (scheduled, rescheduled, cancelled) is appended to
-- interview_history with the previous and new state, so rescheduling never
-- loses what was agreed before.
-- ---------------------------------------------------------------------------

CREATE TABLE interviews (
    id            UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id     UUID         NOT NULL REFERENCES tenants (id) ON DELETE CASCADE,
    application_id UUID        NOT NULL,
    job_id        UUID         NOT NULL,
    job_stage_id  UUID         NOT NULL,
    stage_type    VARCHAR(30)  NOT NULL DEFAULT 'INTERVIEW'
                  CONSTRAINT chk_interviews_stage_type CHECK (stage_type = 'INTERVIEW'),
    start_at      TIMESTAMPTZ  NOT NULL,
    end_at        TIMESTAMPTZ  NOT NULL,
    time_zone     VARCHAR(64)  NOT NULL
                  CONSTRAINT chk_interviews_time_zone CHECK (btrim(time_zone) <> ''),
    location_type VARCHAR(20)  NOT NULL
                  CONSTRAINT chk_interviews_location_type CHECK (location_type IN ('IN_PERSON', 'ONLINE')),
    location      VARCHAR(500) NOT NULL
                  CONSTRAINT chk_interviews_location CHECK (btrim(location) <> ''),
    status        VARCHAR(20)  NOT NULL DEFAULT 'SCHEDULED'
                  CONSTRAINT chk_interviews_status CHECK (status IN ('SCHEDULED', 'RESCHEDULED', 'CANCELLED')),
    created_by    UUID         REFERENCES users (id) ON DELETE SET NULL,
    cancelled_by  UUID         REFERENCES users (id) ON DELETE SET NULL,
    cancelled_at  TIMESTAMPTZ,
    version       BIGINT       NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT chk_interviews_end_after_start CHECK (end_at > start_at),

    -- Same company as the application; deleting an application removes its interviews.
    CONSTRAINT fk_interviews_application FOREIGN KEY (application_id, tenant_id)
        REFERENCES applications (id, tenant_id) ON DELETE CASCADE,

    -- Same vacancy, same company and an actual interview round (V23/V25 target).
    CONSTRAINT fk_interviews_stage FOREIGN KEY (job_stage_id, job_id, tenant_id, stage_type)
        REFERENCES job_stages (id, job_id, tenant_id, stage_type) ON DELETE CASCADE,

    -- Target for panel members and history.
    CONSTRAINT uq_interviews_id_tenant UNIQUE (id, tenant_id)
);

-- A candidate's interviews, oldest first; also backs "my interviews".
CREATE INDEX idx_interviews_application ON interviews (application_id, start_at);
CREATE INDEX idx_interviews_job_stage ON interviews (job_stage_id, start_at);
CREATE INDEX idx_interviews_tenant_status ON interviews (tenant_id, status, start_at);

-- --------------------------------------------------------------- panel chosen
--
-- One row per person on this interview's panel. The service checks each person
-- is on the round's configured job_stage_interviewers panel; the FK to users
-- keeps every row inside the same company.
CREATE TABLE interview_panel_members (
    interview_id UUID        NOT NULL,
    user_id      UUID        NOT NULL,
    tenant_id    UUID        NOT NULL,
    added_at     TIMESTAMPTZ NOT NULL DEFAULT now(),

    PRIMARY KEY (interview_id, user_id),

    CONSTRAINT fk_interview_panel_interview FOREIGN KEY (interview_id, tenant_id)
        REFERENCES interviews (id, tenant_id) ON DELETE CASCADE,
    CONSTRAINT fk_interview_panel_user FOREIGN KEY (user_id, tenant_id)
        REFERENCES users (id, tenant_id) ON DELETE CASCADE
);

-- "My interviews" for an interviewer, and double-booking checks by person.
CREATE INDEX idx_interview_panel_members_user ON interview_panel_members (user_id, tenant_id);

-- ------------------------------------------------------------- change history
--
-- Every scheduled, rescheduled or cancelled change. previous_state/new_state
-- hold the full snapshot of the booking (round, instants, time zone, place and
-- panel ids) as JSON so no detail of a change is lost.
CREATE TABLE interview_history (
    id             UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id      UUID        NOT NULL REFERENCES tenants (id) ON DELETE CASCADE,
    interview_id   UUID        NOT NULL,
    action         VARCHAR(20) NOT NULL
                   CONSTRAINT chk_interview_history_action CHECK (action IN ('SCHEDULED', 'RESCHEDULED', 'CANCELLED')),
    actor_user_id  UUID        REFERENCES users (id) ON DELETE SET NULL,
    previous_state JSONB       NOT NULL DEFAULT '{}'::jsonb
                   CONSTRAINT chk_interview_history_previous CHECK (jsonb_typeof(previous_state) = 'object'),
    new_state      JSONB       NOT NULL DEFAULT '{}'::jsonb
                   CONSTRAINT chk_interview_history_new CHECK (jsonb_typeof(new_state) = 'object'),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT fk_interview_history_interview FOREIGN KEY (interview_id, tenant_id)
        REFERENCES interviews (id, tenant_id) ON DELETE CASCADE
);

CREATE INDEX idx_interview_history_interview ON interview_history (interview_id, created_at);

-- ---------------------------------------------------- Row-Level Security
--
-- Same policy as job_stages (V23), panels (V25) and scorecards (V32).
ALTER TABLE interviews ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation_interviews ON interviews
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

ALTER TABLE interview_panel_members ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation_interview_panel_members ON interview_panel_members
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

ALTER TABLE interview_history ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation_interview_history ON interview_history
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

-- ---------------------------------------------------------------------------
-- V32: Interview scorecards (S8-FS1.1).
--
-- Every interview round of a vacancy (job_stages, V23) gets a scorecard: the
-- criteria its interviewers rate each candidate on, each scored out of 10.
-- Nobody can be moved into an interview round until its scorecard exists; the
-- application module asks StageScorecards before any such move.
--
-- Like the panels (V25), a scorecard lives beside job_stages, which is written
-- once and never changed. The composite foreign key (the V25 target) keeps a
-- scorecard on an interview stage of the same vacancy and company, so the
-- database itself refuses one on any other kind of stage.
-- ---------------------------------------------------------------------------

-- ---------------------------------------------------------------- scorecards
--
-- One row per interview round that has a scorecard. No row means none has
-- been defined yet. stage_type is always INTERVIEW; it is stored only so the
-- foreign key can check it.
CREATE TABLE interview_scorecards (
    id           UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id    UUID        NOT NULL REFERENCES tenants (id) ON DELETE CASCADE,
    job_id       UUID        NOT NULL,
    job_stage_id UUID        NOT NULL,
    stage_type   VARCHAR(30) NOT NULL DEFAULT 'INTERVIEW'
                 CONSTRAINT chk_interview_scorecards_interview CHECK (stage_type = 'INTERVIEW'),
    -- SET NULL for the same reason as V18/V25: losing a person must never take
    -- a vacancy's set-up with them.
    created_by   UUID        REFERENCES users (id) ON DELETE SET NULL,
    updated_by   UUID        REFERENCES users (id) ON DELETE SET NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),

    -- A round has one scorecard at most.
    CONSTRAINT uq_interview_scorecards_stage UNIQUE (job_stage_id),

    -- Same vacancy, same company, and an interview round. Removing the vacancy
    -- removes its stages, and with them their scorecards.
    CONSTRAINT fk_interview_scorecards_stage FOREIGN KEY (job_stage_id, job_id, tenant_id, stage_type)
        REFERENCES job_stages (id, job_id, tenant_id, stage_type) ON DELETE CASCADE,

    -- Target for the criteria's foreign key below.
    CONSTRAINT uq_interview_scorecards_id_tenant UNIQUE (id, tenant_id)
);

-- "A vacancy's scorecards" — the job page and the pipeline board read them by vacancy.
CREATE INDEX idx_interview_scorecards_job ON interview_scorecards (job_id);

-- ------------------------------------------------------------------ criteria
--
-- What a round's interviewers rate, in order: 1 to 20 per scorecard, each
-- scored out of 10. Names are unique within a scorecard, ignoring case.
CREATE TABLE interview_scorecard_criteria (
    id           UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    scorecard_id UUID         NOT NULL,
    tenant_id    UUID         NOT NULL,
    position     INTEGER      NOT NULL
                 CONSTRAINT chk_interview_scorecard_criteria_position CHECK (position BETWEEN 0 AND 19),
    name         VARCHAR(80)  NOT NULL
                 CONSTRAINT chk_interview_scorecard_criteria_name CHECK (btrim(name) <> ''),
    guidance     VARCHAR(300),
    max_score    INTEGER      NOT NULL DEFAULT 10
                 CONSTRAINT chk_interview_scorecard_criteria_max_score CHECK (max_score = 10),
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),

    -- Same company as its scorecard; removing the scorecard removes its criteria.
    CONSTRAINT fk_interview_scorecard_criteria_scorecard FOREIGN KEY (scorecard_id, tenant_id)
        REFERENCES interview_scorecards (id, tenant_id) ON DELETE CASCADE,
    CONSTRAINT uq_interview_scorecard_criteria_position UNIQUE (scorecard_id, position)
);

CREATE UNIQUE INDEX uq_interview_scorecard_criteria_name
    ON interview_scorecard_criteria (scorecard_id, lower(name));

-- ---------------------------------------------------- Row-Level Security
--
-- The same policy as job_stages (V23) and the panels (V25).
ALTER TABLE interview_scorecards ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation_interview_scorecards ON interview_scorecards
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

ALTER TABLE interview_scorecard_criteria ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation_interview_scorecard_criteria ON interview_scorecard_criteria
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

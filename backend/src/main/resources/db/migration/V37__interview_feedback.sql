-- ---------------------------------------------------------------------------
-- V37: Interview feedback and round results (S9-FS2.1).
--
-- Each panel member submits their scores against the round's scorecard once.
-- When every panel member has submitted, the interview stores the average
-- (out of 100, because each criterion is out of 10) and whether it met the
-- round's benchmark (job_stages.benchmark). Submitted feedback is immutable.
-- ---------------------------------------------------------------------------

ALTER TABLE interviews
    ADD COLUMN result_average NUMERIC(5,2)
        CONSTRAINT chk_interviews_result_average
        CHECK (result_average IS NULL OR (result_average >= 0 AND result_average <= 100)),
    ADD COLUMN result_outcome VARCHAR(20)
        CONSTRAINT chk_interviews_result_outcome
        CHECK (result_outcome IS NULL OR result_outcome IN ('PASSED', 'BELOW_PASS_MARK')),
    ADD COLUMN result_recorded_at TIMESTAMPTZ,
    ADD CONSTRAINT chk_interviews_result_complete CHECK (
        (result_outcome IS NULL AND result_average IS NULL AND result_recorded_at IS NULL)
        OR (result_outcome IS NOT NULL AND result_average IS NOT NULL AND result_recorded_at IS NOT NULL)
    );

-- --------------------------------------------------------------- feedback
CREATE TABLE interview_feedback (
    id                  UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id           UUID         NOT NULL REFERENCES tenants (id) ON DELETE CASCADE,
    interview_id        UUID         NOT NULL,
    interviewer_user_id UUID         NOT NULL,
    recommendation      VARCHAR(20)  NOT NULL
                        CONSTRAINT chk_interview_feedback_recommendation
                        CHECK (recommendation IN ('STRONG_HIRE', 'HIRE', 'NO_HIRE', 'STRONG_NO_HIRE')),
    notes               VARCHAR(4000),
    submitted_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),

    -- One submission per panel member per interview.
    CONSTRAINT uq_interview_feedback_interviewer UNIQUE (interview_id, interviewer_user_id),

    -- Target for scores and tenant-scoped lookups.
    CONSTRAINT uq_interview_feedback_id_tenant UNIQUE (id, tenant_id),

    CONSTRAINT fk_interview_feedback_interview FOREIGN KEY (interview_id, tenant_id)
        REFERENCES interviews (id, tenant_id) ON DELETE CASCADE,

    -- Only a member of this interview's panel may be an interviewer here,
    -- and a feedback row can never point at someone from another company.
    CONSTRAINT fk_interview_feedback_panel_member FOREIGN KEY (interview_id, interviewer_user_id)
        REFERENCES interview_panel_members (interview_id, user_id) ON DELETE CASCADE
);

CREATE INDEX idx_interview_feedback_interview ON interview_feedback (interview_id);

-- ----------------------------------------------------------------- scores
--
-- criterion_name/position are snapshotted so later edits to the round's
-- scorecard never rewrite what was submitted. criterion_id is kept while the
-- criterion exists and becomes NULL if a future scorecard edit removes it.
CREATE TABLE interview_feedback_scores (
    id             UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id      UUID         NOT NULL REFERENCES tenants (id) ON DELETE CASCADE,
    feedback_id    UUID         NOT NULL,
    criterion_id   UUID         REFERENCES interview_scorecard_criteria (id) ON DELETE SET NULL,
    criterion_name VARCHAR(80)  NOT NULL
                   CONSTRAINT chk_interview_feedback_score_name CHECK (btrim(criterion_name) <> ''),
    position       INTEGER      NOT NULL
                   CONSTRAINT chk_interview_feedback_score_position CHECK (position BETWEEN 0 AND 19),
    score          INTEGER      NOT NULL
                   CONSTRAINT chk_interview_feedback_score_value CHECK (score BETWEEN 0 AND 10),

    CONSTRAINT fk_interview_feedback_scores_feedback FOREIGN KEY (feedback_id, tenant_id)
        REFERENCES interview_feedback (id, tenant_id) ON DELETE CASCADE,
    CONSTRAINT uq_interview_feedback_score_position UNIQUE (feedback_id, position)
);

CREATE INDEX idx_interview_feedback_scores_feedback ON interview_feedback_scores (feedback_id);

-- ----------------------------------------- new application history type
--
-- The result of the interview (pass mark met or not) is recorded once it is
-- final, alongside the existing application history line types.
ALTER TABLE application_stage_events DROP CONSTRAINT chk_stage_events_type;
ALTER TABLE application_stage_events
    ADD CONSTRAINT chk_stage_events_type CHECK (event_type IN (
        'SUBMITTED', 'AI_SCREENED', 'SCREENING_FAILED', 'SCREENING_SKIPPED',
        'ADVANCED', 'SHORTLISTED', 'STAGE_CHANGED', 'STATUS_CHANGED',
        'REJECTED', 'HIRED', 'WITHDRAWN', 'INTERVIEW_RESULT'
    ));

-- ---------------------------------------------------- Row-Level Security
ALTER TABLE interview_feedback ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation_interview_feedback ON interview_feedback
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

ALTER TABLE interview_feedback_scores ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation_interview_feedback_scores ON interview_feedback_scores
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

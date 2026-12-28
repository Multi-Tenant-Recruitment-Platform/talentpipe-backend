-- ---------------------------------------------------------------------------
-- V39: Stored hybrid match scores per application.
--
-- Keeps ApplicantQueryService sorting/paging 100% in SQL and guarantees the
-- applicants list, applicant review panel, and pipeline board show the exact
-- same score without bumping applications.version during background updates.
-- ---------------------------------------------------------------------------

CREATE TABLE application_match_scores (
    application_id UUID             PRIMARY KEY
                   REFERENCES applications (id) ON DELETE CASCADE,
    tenant_id      UUID             NOT NULL
                   REFERENCES tenants (id) ON DELETE CASCADE,
    job_id         UUID             NOT NULL,
    cv_id          UUID             NOT NULL
                   REFERENCES candidate_cvs (id) ON DELETE CASCADE,
    final_score    SMALLINT         NOT NULL
                   CHECK (final_score BETWEEN 0 AND 100),
    semantic_match SMALLINT         NOT NULL
                   CHECK (semantic_match BETWEEN 0 AND 100),
    raw_score      DOUBLE PRECISION NOT NULL
                   CHECK (raw_score >= 0.0 AND raw_score <= 1.0),
    model_version   VARCHAR(80)      NOT NULL,
    formula_version VARCHAR(64)      NOT NULL,
    matched_skills  TEXT[]           NOT NULL DEFAULT '{}',
    missing_skills  TEXT[]           NOT NULL DEFAULT '{}',
    scored_at       TIMESTAMPTZ      NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ      NOT NULL DEFAULT now(),

    CONSTRAINT fk_app_match_scores_vacancy FOREIGN KEY (job_id, tenant_id)
        REFERENCES job_vacancies (id, tenant_id) ON DELETE CASCADE,
    CONSTRAINT chk_app_match_scores_model_nonblank
        CHECK (btrim(model_version) <> ''),
    CONSTRAINT chk_app_match_scores_formula_nonblank
        CHECK (btrim(formula_version) <> '')
);

CREATE INDEX idx_app_match_scores_tenant_job_score
    ON application_match_scores (tenant_id, job_id, final_score DESC, application_id);

CREATE INDEX idx_app_match_scores_tenant_job_semantic
    ON application_match_scores (tenant_id, job_id, semantic_match DESC, application_id);

CREATE INDEX idx_app_match_scores_cv
    ON application_match_scores (cv_id);

ALTER TABLE application_match_scores ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation_application_match_scores ON application_match_scores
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

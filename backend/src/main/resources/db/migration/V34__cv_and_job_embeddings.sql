-- ---------------------------------------------------------------------------
-- V34: Vector embeddings for CVs and published job vacancies (pgvector).
--
--   1. cv_embeddings   one embedding per extracted CV (tenant-independent)
--   2. job_embeddings  one embedding per published vacancy (tenant-isolated)
--
-- Dimension 768 matches Gemini gemini-embedding-001 output_dimensionality and
-- stays well under pgvector's 2,000-dimension HNSW index limit for vector.
-- ---------------------------------------------------------------------------

-- ---------------------------------------------------------- 1. CV embeddings
--
-- No tenant_id and no RLS: candidate_cvs belong to global candidates (ADR-3,
-- V26), never to a single company. One row per CV via uq_cv_embeddings_cv.
CREATE TABLE cv_embeddings (
    id            UUID         PRIMARY KEY DEFAULT uuid_generate_v4(),
    cv_id         UUID         NOT NULL
                  REFERENCES candidate_cvs (id) ON DELETE CASCADE,
    embedding     vector(768)  NOT NULL,
    content_hash  VARCHAR(64)  NOT NULL,
    model_version VARCHAR(80)  NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT uq_cv_embeddings_cv UNIQUE (cv_id),
    CONSTRAINT chk_cv_embeddings_hash_hex
        CHECK (content_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_cv_embeddings_model_nonblank
        CHECK (btrim(model_version) <> '')
);

-- Fast reuse when an identical extracted CV text is uploaded again.
CREATE INDEX idx_cv_embeddings_content_model
    ON cv_embeddings (content_hash, model_version);

-- HNSW cosine index builds incrementally from zero rows with high recall.
CREATE INDEX idx_cv_embeddings_hnsw_cosine
    ON cv_embeddings USING hnsw (embedding vector_cosine_ops);

-- --------------------------------------------------------- 2. Job embeddings
--
-- Tenant-scoped, mirroring job_stages (V23) and job_screening_criteria (V26).
-- Composite FK guarantees job_embeddings.tenant_id always equals
-- job_vacancies.tenant_id (referencing uq_job_vacancies_id_tenant from V18).
CREATE TABLE job_embeddings (
    id            UUID         PRIMARY KEY DEFAULT uuid_generate_v4(),
    job_id        UUID         NOT NULL,
    tenant_id     UUID         NOT NULL
                  REFERENCES tenants (id) ON DELETE CASCADE,
    embedding     vector(768)  NOT NULL,
    content_hash  VARCHAR(64)  NOT NULL,
    model_version VARCHAR(80)  NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT uq_job_embeddings_job UNIQUE (job_id),
    CONSTRAINT fk_job_embeddings_vacancy FOREIGN KEY (job_id, tenant_id)
        REFERENCES job_vacancies (id, tenant_id) ON DELETE CASCADE,
    CONSTRAINT chk_job_embeddings_hash_hex
        CHECK (content_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_job_embeddings_model_nonblank
        CHECK (btrim(model_version) <> '')
);

CREATE INDEX idx_job_embeddings_tenant
    ON job_embeddings (tenant_id);

CREATE INDEX idx_job_embeddings_hnsw_cosine
    ON job_embeddings USING hnsw (embedding vector_cosine_ops);

-- ---------------------------------------------------- 3. Row-Level Security
--
-- Matches V23 / V26 / V30 policy semantics so company-scoped DB sessions
-- cannot read or compare another tenant's job embeddings.
ALTER TABLE job_embeddings ENABLE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation_job_embeddings ON job_embeddings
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

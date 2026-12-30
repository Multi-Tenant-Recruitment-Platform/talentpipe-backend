-- ---------------------------------------------------------------------------
-- V40: Structured CV details extracted per CV version and editable by the
-- candidate without mutating auth/identity fields or re-embedding raw text.
--
-- Tenant-independent (no tenant_id / RLS), mirroring candidate_cvs (V26) and
-- cv_embeddings (V34) per ADR-3.
-- ---------------------------------------------------------------------------

CREATE TABLE candidate_cv_details (
    cv_id               UUID         PRIMARY KEY,
    candidate_id        UUID         NOT NULL,
    details_status      VARCHAR(20)  NOT NULL DEFAULT 'PENDING'
        CONSTRAINT chk_cv_details_status
        CHECK (details_status IN ('PENDING', 'EXTRACTED', 'EMPTY_OR_SCANNED', 'FAILED')),
    edited_by_candidate BOOLEAN      NOT NULL DEFAULT false,
    full_name           VARCHAR(200),
    email               VARCHAR(255),
    phone               VARCHAR(50),
    location            VARCHAR(255),
    summary             TEXT,
    experience_years    INTEGER
        CONSTRAINT chk_cv_details_exp_years
        CHECK (experience_years IS NULL OR (experience_years BETWEEN 0 AND 70)),
    skills              JSONB        NOT NULL DEFAULT '[]',
    experience          JSONB        NOT NULL DEFAULT '[]',
    education           JSONB        NOT NULL DEFAULT '[]',
    certifications      JSONB        NOT NULL DEFAULT '[]',
    languages           JSONB        NOT NULL DEFAULT '[]',
    model_version       VARCHAR(80),
    extracted_at        TIMESTAMPTZ,
    candidate_edited_at TIMESTAMPTZ,
    version             BIGINT       NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT fk_cv_details_cv FOREIGN KEY (cv_id, candidate_id)
        REFERENCES candidate_cvs (id, candidate_id) ON DELETE CASCADE,
    CONSTRAINT chk_cv_details_arrays CHECK (
        jsonb_typeof(skills) = 'array'
        AND jsonb_typeof(experience) = 'array'
        AND jsonb_typeof(education) = 'array'
        AND jsonb_typeof(certifications) = 'array'
        AND jsonb_typeof(languages) = 'array'
    )
);

CREATE INDEX idx_cv_details_candidate ON candidate_cv_details (candidate_id);

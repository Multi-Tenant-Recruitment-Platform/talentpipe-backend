-- ---------------------------------------------------------------------------
-- V36: Security hardening constraints, indexes, local media URL migration,
--      candidate email-change tokens, and interview scorecard versioning.
-- ---------------------------------------------------------------------------

-- 1. Enforce unique refresh token hashes so concurrent inserts cannot collide.
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'uq_refresh_tokens_token_hash'
    ) THEN
        ALTER TABLE refresh_tokens
            ADD CONSTRAINT uq_refresh_tokens_token_hash UNIQUE (token_hash);
    END IF;
END $$;

-- 2. Case-insensitive email uniqueness for both tenant users and SUPER_ADMINs
--    (NULL != NULL in standard UNIQUE constraints allows duplicate SUPER_ADMIN rows).
CREATE UNIQUE INDEX IF NOT EXISTS uq_users_tenant_email_lower
    ON users (tenant_id, lower(email))
    WHERE tenant_id IS NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uq_users_super_admin_email_lower
    ON users (lower(email))
    WHERE tenant_id IS NULL;

-- 3. Subdomain DNS-label check and URL length bounds (NOT VALID so legacy rows
--    cannot break migration; every new insert/update is strictly enforced).
ALTER TABLE tenants
    ADD CONSTRAINT chk_tenants_subdomain_dns_label
        CHECK (subdomain ~ '^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$') NOT VALID,
    ADD CONSTRAINT chk_tenants_url_lengths
        CHECK (
            (website IS NULL OR char_length(website) <= 2048)
            AND (linkedin_url IS NULL OR char_length(linkedin_url) <= 2048)
            AND (facebook_url IS NULL OR char_length(facebook_url) <= 2048)
            AND (twitter_url IS NULL OR char_length(twitter_url) <= 2048)
            AND (instagram_url IS NULL OR char_length(instagram_url) <= 2048)
        ) NOT VALID;

-- 4. Rewrite legacy LOCAL media URLs to include tenantId for O(1) path lookup
--    without Files.walk. S3/CloudFront URLs are untouched.
UPDATE tenants
SET logo_url = '/api/v1/public/media/tenant/' || id || substring(logo_url FROM length('/api/v1/public/media') + 1)
WHERE logo_url LIKE '/api/v1/public/media/%'
  AND logo_url NOT LIKE '/api/v1/public/media/tenant/%';

UPDATE tenants
SET cover_image_url = '/api/v1/public/media/tenant/' || id || substring(cover_image_url FROM length('/api/v1/public/media') + 1)
WHERE cover_image_url LIKE '/api/v1/public/media/%'
  AND cover_image_url NOT LIKE '/api/v1/public/media/tenant/%';

-- 5. Single-use SHA-256-hashed tokens for verified candidate email changes.
CREATE TABLE IF NOT EXISTS candidate_email_change_tokens (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    candidate_id UUID         NOT NULL REFERENCES candidates (id) ON DELETE CASCADE,
    new_email    VARCHAR(255) NOT NULL,
    token_hash   CHAR(64)     NOT NULL UNIQUE,
    expires_at   TIMESTAMPTZ  NOT NULL,
    used_at      TIMESTAMPTZ,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT chk_candidate_email_change_new_email_lower CHECK (new_email = lower(btrim(new_email)))
);

CREATE INDEX IF NOT EXISTS idx_candidate_email_change_tokens_candidate
    ON candidate_email_change_tokens (candidate_id);

CREATE INDEX IF NOT EXISTS idx_candidate_email_change_tokens_expires
    ON candidate_email_change_tokens (expires_at);

-- 6. Optimistic locking version column for interview scorecards.
ALTER TABLE interview_scorecards
    ADD COLUMN IF NOT EXISTS version INTEGER NOT NULL DEFAULT 0;

-- 7. Expiry indexes supporting periodic token cleanup jobs.
CREATE INDEX IF NOT EXISTS idx_refresh_tokens_expires_at
    ON refresh_tokens (expires_at);

CREATE INDEX IF NOT EXISTS idx_email_verification_tokens_expires_at
    ON email_verification_tokens (expires_at);

CREATE INDEX IF NOT EXISTS idx_password_reset_tokens_expires_at
    ON password_reset_tokens (expires_at);

CREATE INDEX IF NOT EXISTS idx_invitation_tokens_expires_at
    ON invitation_tokens (expires_at);

-- 8. Expand notification types for lockout alerts and verified email changes.
ALTER TABLE notifications DROP CONSTRAINT IF EXISTS notifications_type_check;
ALTER TABLE notifications ADD CONSTRAINT notifications_type_check
    CHECK (type IN ('EMAIL_VERIFICATION', 'PASSWORD_RESET', 'INVITATION', 'APPLICATION_WITHDRAWN',
                    'APPLICATION_REJECTED', 'ACCOUNT_LOCKED', 'EMAIL_CHANGE'));

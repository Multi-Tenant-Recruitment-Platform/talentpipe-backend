-- ---------------------------------------------------------------------------
-- V43: Platform-admin company suspension audit trail (S10-BE1.1).
--
-- Every suspend or reactivate action records who did it, when, and why. The
-- history is append-only; reactivating never deletes earlier suspensions.
-- ---------------------------------------------------------------------------

CREATE TABLE company_suspension_log (
    id            UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id     UUID         NOT NULL REFERENCES tenants (id) ON DELETE CASCADE,
    action        VARCHAR(20)  NOT NULL
                  CONSTRAINT chk_company_suspension_log_action
                  CHECK (action IN ('SUSPENDED', 'REACTIVATED')),
    reason        VARCHAR(500) NOT NULL
                  CONSTRAINT chk_company_suspension_log_reason CHECK (btrim(reason) <> ''),
    actor_user_id UUID         REFERENCES users (id) ON DELETE SET NULL,
    occurred_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_company_suspension_log_tenant
    ON company_suspension_log (tenant_id, occurred_at DESC);

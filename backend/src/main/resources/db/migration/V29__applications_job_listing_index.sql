-- ---------------------------------------------------------------------------
-- V29: Fast per-vacancy application listing and sorting (MRP-361).
--
-- Supports GET /api/v1/jobs/{jobId}/applications across high-volume vacancies
-- (sorted by score or newest first, optionally filtered by status) without
-- scanning the applications table.
-- ---------------------------------------------------------------------------

CREATE INDEX idx_applications_job_tenant_created
    ON applications (job_id, tenant_id, created_at DESC, id DESC);

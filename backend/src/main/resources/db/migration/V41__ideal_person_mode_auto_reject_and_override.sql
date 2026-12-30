-- ---------------------------------------------------------------------------
-- V41: ideal_person_mode on job_vacancies (stored only; scoring deferred),
--      AUTO_REJECTED review status, DECISION_OVERRIDDEN stage event type,
--      and applications.override permission backfill for Recruiter roles.
--      (Owner implicitly holds every permission per V16 / TenantRole.)
-- ---------------------------------------------------------------------------

-- 1. job_vacancies.ideal_person_mode
ALTER TABLE job_vacancies
    ADD COLUMN ideal_person_mode VARCHAR(20) NOT NULL DEFAULT 'OFF'
        CONSTRAINT chk_job_vacancies_ideal_person_mode
        CHECK (ideal_person_mode IN ('OFF', 'EXTRA_SCORE', 'RULE'));

UPDATE job_vacancies
SET ideal_person_mode = 'EXTRA_SCORE'
WHERE ideal_matching_enabled = true;

ALTER TABLE job_vacancies
    ADD CONSTRAINT chk_job_vacancies_ideal_person_mode_available
        CHECK (ideal_person_mode = 'OFF' OR ideal_matching_available);

-- 2. applications.review_status — add AUTO_REJECTED
ALTER TABLE applications DROP CONSTRAINT chk_applications_review_status;
ALTER TABLE applications
    ADD CONSTRAINT chk_applications_review_status
        CHECK (review_status IN (
            'PENDING_SCREENING',
            'AUTO_ADVANCED',
            'MANUAL_REVIEW',
            'ADVANCED_BY_RECRUITER',
            'AUTO_REJECTED',
            'REJECTED',
            'WITHDRAWN'
        ));

-- Index for looking up pending applications when CV extraction completes as unsupported.
CREATE INDEX idx_applications_cv_pending
    ON applications (cv_id)
    WHERE review_status = 'PENDING_SCREENING' AND cv_id IS NOT NULL;

-- 3. application_stage_events.event_type — add DECISION_OVERRIDDEN
ALTER TABLE application_stage_events DROP CONSTRAINT chk_stage_events_type;
ALTER TABLE application_stage_events
    ADD CONSTRAINT chk_stage_events_type CHECK (event_type IN (
        'SUBMITTED', 'AI_SCREENED', 'SCREENING_FAILED', 'SCREENING_SKIPPED',
        'ADVANCED', 'SHORTLISTED', 'STAGE_CHANGED', 'STATUS_CHANGED',
        'REJECTED', 'HIRED', 'WITHDRAWN', 'INTERVIEW_RESULT',
        'DECISION_OVERRIDDEN'
    ));

-- 4. Backfill applications.override on existing Recruiter workspace roles.
--    Owner roles store no permission rows because Owner always holds Permission.all() (V16).
INSERT INTO tenant_role_permissions (role_id, permission)
SELECT tr.id, 'applications.override'
FROM tenant_roles tr
WHERE tr.system_key = 'RECRUITER'
ON CONFLICT DO NOTHING;

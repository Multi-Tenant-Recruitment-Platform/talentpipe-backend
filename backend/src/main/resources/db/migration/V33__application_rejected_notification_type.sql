-- ---------------------------------------------------------------------------
-- V33: Candidate rejection email notification type (MRP-393).
--
-- The screening pipeline sends a candidate one rejection email when their
-- application falls below the manual threshold. Candidate mail is never
-- recorded in the tenant-scoped notifications table (no tenant/users row),
-- but the enum mirrors this CHECK, so the value belongs here too for any
-- future audited use.
-- ---------------------------------------------------------------------------
ALTER TABLE notifications DROP CONSTRAINT IF EXISTS notifications_type_check;
ALTER TABLE notifications ADD CONSTRAINT notifications_type_check
    CHECK (type IN ('EMAIL_VERIFICATION', 'PASSWORD_RESET', 'INVITATION', 'APPLICATION_WITHDRAWN',
                    'APPLICATION_REJECTED'));

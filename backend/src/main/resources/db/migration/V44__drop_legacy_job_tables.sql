-- ---------------------------------------------------------------------------
-- V44: Drop the legacy jobs table (S10-FE1.2).
--
-- V11 originally created `jobs` and made applications reference it. V14 moved
-- applications to `job_vacancies`; no current table or endpoint uses `jobs`
-- anymore. Its entity and service were removed with this change, so drop the
-- unused table and its indexes.
-- ---------------------------------------------------------------------------

DROP TABLE IF EXISTS jobs;

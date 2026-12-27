-- ---------------------------------------------------------------------------
-- V35: Retire prompt-based LLM application_scores table.
--
-- CV-to-job match scores are now computed live from pgvector embeddings
-- (cv_embeddings and job_embeddings, V34) as the single source of truth.
-- ---------------------------------------------------------------------------
DROP TABLE IF EXISTS application_scores;

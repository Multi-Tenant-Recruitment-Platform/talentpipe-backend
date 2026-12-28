ALTER TABLE candidate_cvs
    ADD COLUMN extractor_version VARCHAR(20),
    ADD COLUMN quality_warnings VARCHAR(255);

CREATE INDEX idx_candidate_cvs_hash_status_version
    ON candidate_cvs (file_hash_sha256, extraction_status, extractor_version);

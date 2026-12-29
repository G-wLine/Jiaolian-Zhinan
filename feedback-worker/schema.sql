CREATE TABLE IF NOT EXISTS feedback (
    request_id TEXT NOT NULL PRIMARY KEY,
    fingerprint TEXT NOT NULL,
    client_hash TEXT,
    created_at INTEGER NOT NULL,
    state TEXT NOT NULL CHECK (state IN ('pending','created','rejected','unknown')),
    issue_number INTEGER CHECK (issue_number IS NULL OR issue_number > 0),
    contact_ciphertext TEXT
);
CREATE INDEX IF NOT EXISTS feedback_created ON feedback (created_at);
CREATE INDEX IF NOT EXISTS feedback_client_rate ON feedback (client_hash, created_at);
CREATE INDEX IF NOT EXISTS feedback_contacts ON feedback (created_at) WHERE contact_ciphertext IS NOT NULL;
CREATE INDEX IF NOT EXISTS feedback_active_ips ON feedback (created_at) WHERE client_hash IS NOT NULL;

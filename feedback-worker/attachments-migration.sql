CREATE TABLE IF NOT EXISTS feedback_attachment (
    attachment_id TEXT PRIMARY KEY,
    request_id TEXT NOT NULL,
    slot INTEGER NOT NULL CHECK (slot BETWEEN 0 AND 3),
    fingerprint TEXT NOT NULL,
    client_hash TEXT,
    created_at INTEGER NOT NULL,
    kind TEXT NOT NULL CHECK (kind IN ('image','video')),
    link TEXT,
    attempted_at INTEGER NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 1 CHECK (attempts BETWEEN 1 AND 2),
    UNIQUE (request_id,slot)
);
CREATE INDEX IF NOT EXISTS feedback_attachment_created ON feedback_attachment(created_at);
CREATE INDEX IF NOT EXISTS feedback_attachment_client ON feedback_attachment(client_hash,created_at);

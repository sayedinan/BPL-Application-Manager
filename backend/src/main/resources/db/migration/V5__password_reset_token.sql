-- One-time password reset links. Only SHA-256(token) is stored, never the token.
-- Timestamps are epoch millis like the other tables.
CREATE TABLE password_reset_token (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id     TEXT    NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash  TEXT    NOT NULL UNIQUE,   -- 64 hex chars
    expires_at  INTEGER NOT NULL,
    used_at     INTEGER,
    created_at  INTEGER NOT NULL
);
CREATE INDEX idx_password_reset_token_user ON password_reset_token(user_id);

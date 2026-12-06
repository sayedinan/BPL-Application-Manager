-- Existing applications are Linux hosts running bash.
-- No CHECK: SQLite cannot change one later, so Java enforces the values.
ALTER TABLE applications ADD COLUMN script_type TEXT NOT NULL DEFAULT 'BASH';

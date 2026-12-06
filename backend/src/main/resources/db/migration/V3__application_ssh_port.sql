-- Existing applications get 22, the port they have always used.
-- No CHECK on the range: SQLite cannot change one later, so Java validates 1-65535.
ALTER TABLE applications ADD COLUMN ssh_port INTEGER NOT NULL DEFAULT 22;

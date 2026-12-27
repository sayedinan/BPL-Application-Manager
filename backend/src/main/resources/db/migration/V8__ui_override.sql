-- Replaces text or an icon shown in the web app. Empty means every default, which is in the frontend code.
CREATE TABLE ui_override (
    key   TEXT NOT NULL PRIMARY KEY CHECK (length(key) BETWEEN 1 AND 100 AND key NOT GLOB '*[^A-Za-z0-9.]*'),
    value TEXT NOT NULL CHECK (length(value) <= 500 AND length(trim(value)) > 0)
);

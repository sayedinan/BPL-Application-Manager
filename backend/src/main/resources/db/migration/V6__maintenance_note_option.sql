CREATE TABLE maintenance_note_option (
    id   INTEGER PRIMARY KEY AUTOINCREMENT,
    note TEXT NOT NULL UNIQUE CHECK (length(note) BETWEEN 1 AND 200)
);

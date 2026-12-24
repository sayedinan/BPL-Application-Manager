-- OR IGNORE: a note may already have been added by hand, and note is UNIQUE.
INSERT OR IGNORE INTO maintenance_note_option (note) VALUES
    ('Monthly update'),
    ('Security patch');

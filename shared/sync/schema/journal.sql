CREATE TABLE IF NOT EXISTS fn_sync_state (
    singleton INTEGER NOT NULL PRIMARY KEY CHECK (singleton = 1),
    vault TEXT,
    enabled INTEGER NOT NULL DEFAULT 0,
    applying INTEGER NOT NULL DEFAULT 0,
    last_success INTEGER
);
INSERT OR IGNORE INTO fn_sync_state(singleton) VALUES(1);
CREATE TABLE IF NOT EXISTS fn_sync_ops (
    seq INTEGER PRIMARY KEY AUTOINCREMENT,
    id TEXT NOT NULL UNIQUE,
    note_id TEXT NOT NULL,
    parents TEXT NOT NULL,
    body TEXT,
    created_ms INTEGER,
    updated_ms INTEGER,
    favorite INTEGER,
    remind_ms INTEGER,
    pushed INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS fn_sync_ops_note ON fn_sync_ops(note_id);
CREATE INDEX IF NOT EXISTS fn_sync_ops_pending ON fn_sync_ops(pushed, seq);
CREATE TABLE IF NOT EXISTS fn_sync_heads (
    note_id TEXT NOT NULL,
    id TEXT NOT NULL,
    PRIMARY KEY (note_id, id)
);
CREATE TABLE IF NOT EXISTS fn_sync_seen (
    file_id TEXT NOT NULL PRIMARY KEY,
    op_id TEXT NOT NULL
);

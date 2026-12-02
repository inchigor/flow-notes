# Flow Notes data exchange

Both apps export a UTF-8 [JSON array of notes](formats/notes.schema.json). An ID identifies a note across exports and imports. Both apps keep an existing note when an import repeats its ID. Timestamps use RFC 3339. `favorite` is the integer `0` or `1`, and `remind_at` can be omitted or null.

macOS automatic backups wrap the array in an object with `format: "flow-notes-backup"`, `version: 1`, `created_at`, `notes`, and `settings`. Android accepts this envelope and imports its notes. Use a manual JSON export for transfers in either direction.

[notes.json](fixtures/notes.json) contains synthetic notes with Unicode, a line break, two favorite states, and reminder timestamps. The macOS and Android import tests use the same file. Android tests use a fixed clock to cover both future and expired reminders.

The [sync protocol](sync/PROTOCOL.md) is versioned separately from portable exports. The [wire fixture](fixtures/sync-v1.json) and [causal history fixture](fixtures/sync-history-v1.json) are synthetic and shared by both sync test suites.

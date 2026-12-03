# Flow Notes data exchange

Both apps export a UTF-8 [JSON array of notes](formats/notes.schema.json). An ID identifies a note across exports and imports. Both apps keep an existing note when an import repeats its ID. Timestamps use RFC 3339. `favorite` is the integer `0` or `1`, and `remind_at` can be omitted or null.

macOS automatic backups wrap the array in an object with `format: "flow-notes-backup"`, `version: 1`, `created_at`, `notes`, and `settings`. Android accepts this envelope and imports its notes. Use a manual JSON export for transfers in either direction.

[notes.json](fixtures/notes.json) contains synthetic notes with Unicode, a line break, two favorite states, and reminder timestamps. The macOS and Android import tests use the same file. Android tests use a fixed clock to cover both future and expired reminders.

The [sync protocol](sync/PROTOCOL.md) is versioned separately from portable exports. The [wire fixture](fixtures/sync-v1.json) and [causal history fixture](fixtures/sync-history-v1.json) are synthetic and shared by both sync test suites.

## Photos

A regular JSON export contains text notes and remains readable by 2.0.0.
Use **Export backup with images** to include the originals and their optional
comments. Both apps restore either format. On macOS, automatic backups use
ZIP when the snapshot contains photos and JSON otherwise.

An image backup is a ZIP with `notes.json` as its first entry and one entry
named `images/<sha256>` for each distinct original. The metadata uses
`format: "flow-notes-backup"` and `version: 2`. A photo note adds an
`image` field with the lowercase SHA-256 and may have empty `text`.
Restore verifies the archive and each image hash before inserting notes.
Existing records with the same ID are kept. Thumbnails are regenerated.
Backups contain the unencrypted original bytes, including any metadata
already present in the image.

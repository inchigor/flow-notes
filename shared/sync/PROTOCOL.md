# Flow Notes sync protocol v1

The portable note export is a separate format. A sync vault exchanges immutable
operations through the signed-in account's Google Drive `appDataFolder`. SQLite
on each device remains the source for offline reads and writes.

- A recovery key is `fn1-` followed by the unpadded base64url encoding of 32
  random bytes. Vault ID is the lowercase hexadecimal first 16 bytes of
  SHA-256 over UTF-8 `Flow Notes sync vault v1:` followed by the decoded bytes.
  The AES key is SHA-256 over UTF-8 `Flow Notes sync encryption v1:` followed by
  the decoded bytes.
- Each Drive file is named `fn1-<vault ID>-<operation ID>`. It contains binary
  byte `01`, a random 12-byte nonce, then AES-256-GCM ciphertext with the
  16-byte tag appended. Associated data is the exact UTF-8 filename. Note IDs,
  content, timestamps, relationships and tombstones are inside the envelope.
  The provider sees opaque names, sizes and activity.
- A new vault uploads a marker before it can exchange notes. Its ID is the
  first 16 bytes of SHA-256 over UTF-8 `Flow Notes sync marker v1:` followed by
  the hex vault ID. It uses the same envelope and has note ID
  `sync-vault-marker-<vault ID>`, empty parents and null note. It is authenticated
  at setup and on each pass. A missing marker stops the transfer, preventing
  uploads to the wrong account.
- Plaintext is UTF-8 JSON with `version: 1`, `id` (32 lowercase hex digits),
  `noteId`, `parents` (sorted unique operation IDs of this note) and `note`.
  `note` is null for a tombstone or an object containing `text`, `createdMs`,
  `updatedMs`, `favorite` and `remindMs` (nullable). Times are Unix epoch
  milliseconds. A consumed reminder is synced as null. Each device schedules
  reminders locally, so two offline devices can both notify.
- Each new local operation names the known heads. The first enable records the
  current local notes as independent roots. No wall clock determines causality.
  Replays deduplicate by operation ID. A remote batch whose parents are missing,
  cyclic or from a different note is left unapplied. Local changes and their
  journal records commit in the same SQLite transaction.
- The greatest live head by lexicographic ID is the original note. A concurrent
  live edit survives a tombstone; a causally later tombstone removes the note.
  A live head differing in content, favorite or reminder from the winner is
  retained as an independent note with ID `sync-conflict-<head ID>`. Its root
  operation ID is the first 16 bytes of SHA-256 over UTF-8
  `Flow Notes sync conflict v1:` followed by the head ID. Its content and
  timestamps come from that head. Existing copies remain independent of future
  changes to the original. Undo adds a live operation descended from the
  deletion and other known heads.
- An authenticated duplicate file representing the same operation is harmless.
  Clients remember processed Drive IDs and verify operation identity when
  re-pulling. Writers send their pending operations in local sequence order.
  The plaintext size limit is 8 MiB per revision. This version has no remote history compaction. An unbounded vault will
  eventually need batching and compaction.

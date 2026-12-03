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

## Image notes

Image-capable clients use the same vault, recovery key and marker. Text notes
continue to use the unchanged v1 namespace and the unchanged JSON envelope.
A 2.0.0 client lists only `fn1-<vault ID>-`, so it can still read and write text
notes in the same vault. A photo and its comment are visible to image-capable
clients.

- Image revisions use `fni1-<vault ID>-<operation ID>`. They use the v1
  binary AES-256-GCM envelope with the complete filename as associated data.
  The plaintext operation has `version: 2` and the same fields as v1. A live
  note adds an `image` field containing the lowercase hex SHA-256 of the
  original file. Its `text` may be empty. A deletion keeps `version: 2` and
  sets `note` to null. All revisions of a note belong to one version.
- Originals use `fnb1-<vault ID>-<opaque image ID>`. The opaque ID is the
  lowercase hex of the first 16 bytes of SHA-256 over UTF-8
  `Flow Notes sync image name v1:`, the 32-byte vault seed, and the 64
  ASCII bytes of the image SHA-256, in that order. Each original is encrypted
  with the same envelope and its own random nonce. The plaintext is the
  original file bytes, up to 24 MiB. The plaintext image hash does not appear
  in the Drive filename. A thumbnail is generated locally.
- A writer uploads the original before publishing a revision that refers to
  it. If Drive already lists that name, the writer authenticates the existing
  object and verifies its hash before publishing a revision. A failed
  transfer leaves its revision queued. If an upload is retried after the
  response is lost, matching original or revision files can be replayed.
  Image transfers over 5,000,000 bytes use a Drive upload session.
- A reader verifies the envelope, hash and availability of originals for the
  projected live notes and conflict copies before committing the image
  revisions. An interrupted or incomplete image transfer leaves that batch
  unapplied. Text notes continue to synchronize in the same pass. A new
  device does not download the original for a causally deleted note, unless
  another live note also refers to it.
- SQLite stores references only. Local cleanup protects active note
  references, unsent sync revisions, and notes still available through Undo.
  Files outside those references can be collected once they are seven days
  old. Drive originals and the causal history are retained. Removing those
  objects safely requires a vault compaction protocol.

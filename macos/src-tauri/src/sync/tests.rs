use std::cell::RefCell;

use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine};
use rusqlite::Connection;
use serde::Deserialize;

use super::*;

const WIRE: &str = include_str!("../../../../shared/fixtures/sync-v1.json");
const HISTORY: &str = include_str!("../../../../shared/fixtures/sync-history-v1.json");

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Wire {
    recovery_key: String,
    vault: String,
    marker_id: String,
    conflict_op_id: String,
    filename: String,
    envelope: String,
    operation: Operation,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct History {
    original: Operation,
    concurrent_edit: Operation,
    concurrent_favorite_reminder: Operation,
    tombstone: Operation,
    undo: Operation,
    missing_parent: Operation,
    different_note: Operation,
    concurrent_delete: Operation,
}

#[test]
fn shared_wire_authenticates_the_filename_and_body() {
    let wire: Wire = serde_json::from_str(WIRE).unwrap();
    let vault = Vault::parse(&wire.recovery_key).unwrap();
    assert_eq!(vault.id, wire.vault);
    assert_eq!(vault.marker().id, wire.marker_id);
    assert_eq!(wire.operation.conflict_copy().id, wire.conflict_op_id);
    let mut envelope = URL_SAFE_NO_PAD.decode(wire.envelope).unwrap();
    assert_eq!(
        vault.decrypt(&wire.filename, &envelope).unwrap(),
        wire.operation
    );
    let own = vault
        .encrypt_with_nonce(&wire.operation, envelope[1..13].try_into().unwrap())
        .unwrap();
    assert_eq!(envelope, own);
    assert_eq!(vault.decrypt(&wire.filename, &own).unwrap(), wire.operation);
    let wrong = format!("{}00000000000000000000000000000002", vault.prefix());
    assert!(vault.decrypt(&wrong, &envelope).is_err());
    let end = envelope.len() - 1;
    envelope[end] ^= 1;
    assert!(vault.decrypt(&wire.filename, &envelope).is_err());
}

fn database() -> Connection {
    let mut db = Connection::open_in_memory().unwrap();
    crate::create_schema(&db).unwrap();
    install(&mut db).unwrap();
    db
}

fn has_note(db: &Connection, id: &str) -> bool {
    crate::select_note(db, id).unwrap().is_some()
}

#[test]
fn shared_history_keeps_conflicts_applies_tombstones_and_undo_and_rejects_bad_parents() {
    let history: History = serde_json::from_str(HISTORY).unwrap();
    let mut db = database();
    journal::enable(&mut db, &"a".repeat(32)).unwrap();
    let id = history.original.note_id.clone();
    journal::apply(
        &mut db,
        &[
            ("edited".into(), history.concurrent_edit.clone()),
            ("favored".into(), history.concurrent_favorite_reminder),
            ("root".into(), history.original),
            ("delete-branch".into(), history.concurrent_delete),
        ],
    )
    .unwrap();
    let original = crate::select_note(&db, &id).unwrap().unwrap();
    assert_eq!(original.text, "Edited on macOS");
    assert!(original.favorite);
    assert!(original.remind_at.is_some());
    let conflict = history.concurrent_edit.conflict_copy();
    assert!(has_note(&db, &conflict.note_id));

    // The later tombstone must cover the previously observed branch heads.
    let mut tombstone = history.tombstone;
    tombstone
        .parents
        .push("0000000000000000000000000000000a".into());
    journal::apply(&mut db, &[("deleted".into(), tombstone)]).unwrap();
    assert!(!has_note(&db, &id));
    assert!(has_note(&db, &conflict.note_id));
    journal::apply(&mut db, &[("undo".into(), history.undo)]).unwrap();
    assert!(has_note(&db, &id));

    assert!(journal::apply(&mut db, &[("missing".into(), history.missing_parent)]).is_err());
    assert!(journal::apply(&mut db, &[("wrong-note".into(), history.different_note)]).is_err());
    assert!(!journal::seen(&db).unwrap().contains_key("missing"));
    assert!(has_note(&db, &id));
}

fn insert(db: &Connection, id: &str, body: &str) {
    db.execute(
        "INSERT INTO notes(id,text,created_at,updated_at) VALUES(?1,?2,?3,?3)",
        [id, body, "2026-12-01T10:00:00.001Z"],
    )
    .unwrap();
}

#[test]
fn note_and_journal_commit_together_and_paused_edits_are_retained() {
    let mut db = database();
    insert(&db, "local", "first");
    insert(&db, "removed-before-consent", "must stay local");
    crate::delete_note_by_id(&db, "removed-before-consent").unwrap();
    assert!(journal::pending(&db, 1).unwrap().is_empty());
    journal::enable(&mut db, &"a".repeat(32)).unwrap();
    assert_eq!(journal::pending(&db, 1).unwrap().len(), 1);
    let tx = db.transaction().unwrap();
    insert(&tx, "uncommitted", "rollback");
    tx.rollback().unwrap();
    assert_eq!(journal::pending(&db, 1).unwrap().len(), 1);
    assert!(!has_note(&db, "uncommitted"));
    journal::disable(&db).unwrap();
    let deleted =
        crate::delete_notes_in_transaction(&mut db, &["local".into()], &Default::default())
            .unwrap();
    let pending = journal::pending(&db, 1).unwrap();
    assert!(pending[1].note.is_none());
    assert_eq!(pending[1].parents, [pending[0].id.clone()]);
    crate::restore_notes_in_transaction(&mut db, &deleted).unwrap();
    let pending = journal::pending(&db, 1).unwrap();
    assert_eq!(pending[2].parents, [pending[1].id.clone()]);
    assert!(pending[2].note.is_some());
    assert!(!journal::state(&db).unwrap().enabled);
}

#[derive(Default)]
struct MemoryDrive(RefCell<Vec<(String, Vec<u8>)>>);

impl Storage for MemoryDrive {
    fn list(&self, prefix: &str) -> Result<Vec<RemoteFile>> {
        Ok(self
            .0
            .borrow()
            .iter()
            .enumerate()
            .rev()
            .filter(|(_, file)| file.0.starts_with(prefix))
            .map(|(id, file)| RemoteFile {
                id: id.to_string(),
                name: file.0.clone(),
            })
            .collect())
    }

    fn download(&self, file: &RemoteFile) -> Result<Vec<u8>> {
        Ok(self.0.borrow()[file.id.parse::<usize>().unwrap()].1.clone())
    }

    fn upload(&self, name: &str, data: &[u8]) -> Result<String> {
        let mut files = self.0.borrow_mut();
        let id = files.len().to_string();
        files.push((name.into(), data.to_vec()));
        Ok(id)
    }
}

#[test]
fn two_independent_databases_exchange_encrypted_changes_and_deduplicate_replays() {
    let vault = Vault::new().unwrap();
    let marker = vault.marker();
    let drive = MemoryDrive::default();
    let mut mac = database();
    let mut second = database();
    insert(&mac, "mac", "Synthetic Mac");
    insert(&second, "second", "Synthetic second device");
    journal::enable(&mut mac, &vault.id).unwrap();
    journal::enable(&mut second, &vault.id).unwrap();
    let mac = Mutex::new(mac);
    let second = Mutex::new(second);
    assert!(transfer(&mac, &drive, &vault, None, |_| {}).is_err());
    assert!(drive.0.borrow().is_empty());
    drive
        .upload(
            &(vault.prefix() + &marker.id),
            &vault.encrypt(&marker).unwrap(),
        )
        .unwrap();
    transfer(&mac, &drive, &vault, None, |_| {}).unwrap();
    transfer(&second, &drive, &vault, None, |_| {}).unwrap();
    transfer(&mac, &drive, &vault, None, |_| {}).unwrap();
    assert!(has_note(&mac.lock().unwrap(), "second"));
    assert!(has_note(&second.lock().unwrap(), "mac"));
    assert_eq!(drive.0.borrow().len(), 3);
    transfer(&mac, &drive, &vault, None, |_| {}).unwrap();
    assert_eq!(drive.0.borrow().len(), 3);
    assert!(drive
        .0
        .borrow()
        .iter()
        .all(|(_, bytes)| !bytes.windows(9).any(|chunk| chunk == b"Synthetic")));
}

const PHOTO: &[u8] = include_bytes!("../../../../shared/fixtures/photo.png");
const IMAGE_WIRE: &str = include_str!("../../../../shared/fixtures/sync-image-v2.json");

#[test]
fn shared_photo_wire_authenticates_the_revision_and_original() {
    let wire: serde_json::Value = serde_json::from_str(IMAGE_WIRE).unwrap();
    let vault = Vault::parse(wire["recoveryKey"].as_str().unwrap()).unwrap();
    let op: Operation = serde_json::from_value(wire["operation"].clone()).unwrap();
    let image = op.note.as_ref().unwrap().image.as_ref().unwrap();
    let blob_name = wire["blobName"].as_str().unwrap();
    let op_name = wire["operationName"].as_str().unwrap();
    let doc = URL_SAFE_NO_PAD.decode(wire["operationEnvelope"].as_str().unwrap()).unwrap();
    let mut blob = URL_SAFE_NO_PAD.decode(wire["blobEnvelope"].as_str().unwrap()).unwrap();
    assert_eq!(vault.operation_name(&op), op_name);
    assert_eq!(vault.blob_name(image), blob_name);
    assert_eq!(vault.decrypt(op_name, &doc).unwrap(), op);
    assert_eq!(vault.encrypt_with_nonce(&op, doc[1..13].try_into().unwrap()).unwrap(), doc);
    assert_eq!(vault.decrypt_image(image, blob_name, &blob).unwrap(), PHOTO);
    assert!(vault.decrypt(&op_name.replace("fni1-", "fn1-"), &doc).is_err());
    blob[30] ^= 1;
    assert!(vault.decrypt_image(image, blob_name, &blob).is_err());
}

#[test]
fn photo_sync_retries_and_projects_only_after_the_original_is_present() {
    use std::{cell::Cell, fs};
    let root = std::env::temp_dir().join(format!("flow-notes-photos-{}", uuid::Uuid::new_v4()));
    let first_images = ImageStore::new(&root.join("first")).unwrap();
    let next_images = ImageStore::new(&root.join("next")).unwrap();
    let third_images = ImageStore::new(&root.join("third")).unwrap();
    let image = first_images.install(PHOTO, None).unwrap();
    let vault = Vault::new().unwrap();
    let drive = MemoryDrive::default();
    struct Faults<'a> {
        inner: &'a MemoryDrive,
        lose_blob_response: Cell<bool>,
        hide_blobs: Cell<bool>,
    }
    impl Storage for Faults<'_> {
        fn list(&self, prefix: &str) -> Result<Vec<RemoteFile>> {
            if self.hide_blobs.get() && prefix.starts_with("fnb1-") { return Ok(Vec::new()); }
            self.inner.list(prefix)
        }
        fn download(&self, file: &RemoteFile) -> Result<Vec<u8>> {
            self.inner.download(file)
        }
        fn upload(&self, name: &str, data: &[u8]) -> Result<String> {
            let id = self.inner.upload(name, data)?;
            if name.starts_with("fnb1-") && self.lose_blob_response.replace(false) {
                return Err("Synthetic connection loss after storing the original".into());
            }
            Ok(id)
        }
    }

    let faults = Faults { inner: &drive, lose_blob_response: Cell::new(true), hide_blobs: Cell::new(false) };
    let marker = vault.marker();
    faults.upload(&vault.operation_name(&marker), &vault.encrypt(&marker).unwrap()).unwrap();
    let mut first = database();
    let mut next = database();
    let mut old = database();
    journal::enable(&mut first, &vault.id).unwrap();
    journal::enable(&mut next, &vault.id).unwrap();
    journal::enable(&mut old, &vault.id).unwrap();
    insert(&first, "text-only", "Text for 2.0.0");
    let photo = crate::insert_note(&first, "", true, Some("2030-01-01T10:00:00Z".into()), Some(image.clone())).unwrap();
    let first = Mutex::new(first);
    let next = Mutex::new(next);
    let old = Mutex::new(old);

    assert!(transfer(&first, &faults, &vault, Some(&first_images), |_| {}).is_err());
    assert!(drive.list(&vault.image_prefix()).unwrap().is_empty());
    assert_eq!(drive.list(&vault.blob_prefix()).unwrap().len(), 1);
    transfer(&first, &faults, &vault, Some(&first_images), |_| {}).unwrap();
    assert_eq!(drive.list(&vault.blob_prefix()).unwrap().len(), 1);
    faults.hide_blobs.set(true);
    assert!(transfer(&next, &faults, &vault, Some(&next_images), |_| {}).is_err());
    assert!(!has_note(&next.lock().unwrap(), &photo.id));
    assert!(has_note(&next.lock().unwrap(), "text-only"));
    transfer(&old, &faults, &vault, None, |_| {}).unwrap();
    assert!(!has_note(&old.lock().unwrap(), &photo.id));
    assert!(has_note(&old.lock().unwrap(), "text-only"));

    faults.hide_blobs.set(false);
    transfer(&next, &faults, &vault, Some(&next_images), |_| {}).unwrap();
    let synced = crate::select_note(&next.lock().unwrap(), &photo.id).unwrap().unwrap();
    assert_eq!(synced.image.as_deref(), Some(image.as_str()));
    assert!(synced.favorite && synced.remind_at.is_some());
    assert_eq!(next_images.bytes(&image).unwrap(), PHOTO);
    let deleted = crate::delete_notes_in_transaction(&mut first.lock().unwrap(), &[photo.id.clone()], &Default::default()).unwrap();
    transfer(&first, &faults, &vault, Some(&first_images), |_| {}).unwrap();
    transfer(&next, &faults, &vault, Some(&next_images), |_| {}).unwrap();
    assert!(!has_note(&next.lock().unwrap(), &photo.id));

    // A joining device does not download the original for a causally deleted note.
    let mut third = database();
    journal::enable(&mut third, &vault.id).unwrap();
    let third = Mutex::new(third);
    faults.hide_blobs.set(true);
    transfer(&third, &faults, &vault, Some(&third_images), |_| {}).unwrap();
    assert!(!third_images.contains(&image));

    faults.hide_blobs.set(false);
    crate::restore_notes_in_transaction(&mut first.lock().unwrap(), &deleted).unwrap();
    transfer(&first, &faults, &vault, Some(&first_images), |_| {}).unwrap();
    transfer(&third, &faults, &vault, Some(&third_images), |_| {}).unwrap();
    assert!(has_note(&third.lock().unwrap(), &photo.id));
    assert_eq!(third_images.bytes(&image).unwrap(), PHOTO);
    fs::remove_dir_all(root).unwrap();
}

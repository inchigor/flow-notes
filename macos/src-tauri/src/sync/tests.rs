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
    assert!(journal::pending(&db).unwrap().is_empty());
    journal::enable(&mut db, &"a".repeat(32)).unwrap();
    assert_eq!(journal::pending(&db).unwrap().len(), 1);
    let tx = db.transaction().unwrap();
    insert(&tx, "uncommitted", "rollback");
    tx.rollback().unwrap();
    assert_eq!(journal::pending(&db).unwrap().len(), 1);
    assert!(!has_note(&db, "uncommitted"));
    journal::disable(&db).unwrap();
    let deleted =
        crate::delete_notes_in_transaction(&mut db, &["local".into()], &Default::default())
            .unwrap();
    let pending = journal::pending(&db).unwrap();
    assert!(pending[1].note.is_none());
    assert_eq!(pending[1].parents, [pending[0].id.clone()]);
    crate::restore_notes_in_transaction(&mut db, &deleted).unwrap();
    let pending = journal::pending(&db).unwrap();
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
    assert!(transfer(&mac, &drive, &vault, |_| {}).is_err());
    assert!(drive.0.borrow().is_empty());
    drive
        .upload(
            &(vault.prefix() + &marker.id),
            &vault.encrypt(&marker).unwrap(),
        )
        .unwrap();
    transfer(&mac, &drive, &vault, |_| {}).unwrap();
    transfer(&second, &drive, &vault, |_| {}).unwrap();
    transfer(&mac, &drive, &vault, |_| {}).unwrap();
    assert!(has_note(&mac.lock().unwrap(), "second"));
    assert!(has_note(&second.lock().unwrap(), "mac"));
    assert_eq!(drive.0.borrow().len(), 3);
    transfer(&mac, &drive, &vault, |_| {}).unwrap();
    assert_eq!(drive.0.borrow().len(), 3);
    assert!(drive
        .0
        .borrow()
        .iter()
        .all(|(_, bytes)| !bytes.windows(9).any(|chunk| chunk == b"Synthetic")));
}

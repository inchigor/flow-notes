use std::collections::{BTreeMap, BTreeSet, HashMap, VecDeque};

use chrono::{DateTime, SecondsFormat, Utc};
use rusqlite::{params, Connection, OptionalExtension, Row};

use super::protocol::{same_content, NoteData, Operation, Result};

const SCHEMA: &str = include_str!("../../../../shared/sync/schema/journal.sql");
const OP_COLUMNS: &str = "id,note_id,parents,body,created_ms,updated_ms,favorite,remind_ms,image,version";

#[derive(Default)]
pub struct JournalState {
    pub vault: Option<String>,
    pub enabled: bool,
    pub last_success: Option<i64>,
}

pub fn install(db: &mut Connection) -> Result<()> {
    let tx = db.transaction().map_err(database_error)?;
    tx.execute_batch(SCHEMA).map_err(database_error)?;
    let mut statement = tx.prepare("PRAGMA table_info(fn_sync_ops)").map_err(database_error)?;
    let columns = statement.query_map([], |row| row.get::<_, String>(1)).map_err(database_error)?
        .collect::<rusqlite::Result<Vec<_>>>().map_err(database_error)?;
    drop(statement);
    if !columns.iter().any(|column| column == "image") {
        tx.execute_batch("ALTER TABLE fn_sync_ops ADD COLUMN image TEXT;
            ALTER TABLE fn_sync_ops ADD COLUMN version INTEGER NOT NULL DEFAULT 1;").map_err(database_error)?;
    }
    for (name, action, change) in [
        ("insert", "INSERT", "NEW"),
        ("update", "UPDATE", "NEW"),
        ("delete", "DELETE", "OLD"),
    ] {
        let id = format!("{change}.id");
        let body = if action == "DELETE" {
            format!("NULL,NULL,NULL,NULL,NULL,NULL,CASE WHEN {change}.image IS NULL THEN 1 ELSE 2 END")
        } else {
            snapshot(change)
        };
        let trigger = format!(
            "DROP TRIGGER IF EXISTS fn_sync_capture_{name};
             CREATE TRIGGER fn_sync_capture_{name} AFTER {action} ON notes
             WHEN (SELECT vault IS NOT NULL AND applying=0 FROM fn_sync_state WHERE singleton=1)
             BEGIN
               INSERT INTO fn_sync_ops({OP_COLUMNS}) VALUES(lower(hex(randomblob(16))),{id},
                 COALESCE((SELECT group_concat(id, ',') FROM
                   (SELECT id FROM fn_sync_heads WHERE note_id={id} ORDER BY id)), ''),{body});
               DELETE FROM fn_sync_heads WHERE note_id={id};
               INSERT INTO fn_sync_heads(note_id,id)
                 SELECT note_id,id FROM fn_sync_ops WHERE seq=last_insert_rowid();
             END;"
        );
        tx.execute_batch(&trigger).map_err(database_error)?;
    }
    tx.commit().map_err(database_error)
}

fn millis(sql: &str) -> String {
    format!("CAST(strftime('%s',{sql}) AS INTEGER)*1000+CAST(substr(strftime('%f',{sql}),4,3) AS INTEGER)")
}

fn snapshot(row: &str) -> String {
    let now = millis("'now'");
    let created = millis(&format!("{row}.created_at"));
    let updated = millis(&format!("{row}.updated_at"));
    let reminder = millis(&format!("{row}.remind_at"));
    format!("{row}.text,COALESCE({created},{now}),COALESCE({updated},{created},{now}),COALESCE({row}.favorite,0)<>0,{reminder},{row}.image,CASE WHEN {row}.image IS NULL THEN 1 ELSE 2 END")
}

pub fn state(db: &Connection) -> Result<JournalState> {
    db.query_row(
        "SELECT vault,enabled,last_success FROM fn_sync_state WHERE singleton=1",
        [],
        |row| {
            Ok(JournalState {
                vault: row.get(0)?,
                enabled: row.get(1)?,
                last_success: row.get(2)?,
            })
        },
    )
    .map_err(database_error)
}

pub fn enable(db: &mut Connection, vault: &str) -> Result<()> {
    let tx = db.transaction().map_err(database_error)?;
    match state(&tx)?.vault {
        Some(existing) if existing != vault => {
            return Err("This database is linked to a different recovery key".into())
        }
        None => {
            tx.execute(
                &format!(
                    "INSERT INTO fn_sync_ops({OP_COLUMNS})
                SELECT lower(hex(randomblob(16))),n.id,'',{} FROM notes n",
                    snapshot("n")
                ),
                [],
            )
            .map_err(database_error)?;
            tx.execute(
                "INSERT INTO fn_sync_heads(note_id,id) SELECT note_id,id FROM fn_sync_ops",
                [],
            )
            .map_err(database_error)?;
        }
        Some(_) => {}
    }
    tx.execute(
        "UPDATE fn_sync_state SET vault=?1,enabled=1 WHERE singleton=1",
        [vault],
    )
    .map_err(database_error)?;
    tx.commit().map_err(database_error)
}

pub fn disable(db: &Connection) -> Result<()> {
    db.execute("UPDATE fn_sync_state SET enabled=0 WHERE singleton=1", [])
        .map_err(database_error)?;
    Ok(())
}

pub fn record_success(db: &Connection) -> Result<()> {
    db.execute(
        "UPDATE fn_sync_state SET last_success=?1 WHERE singleton=1",
        [Utc::now().timestamp_millis()],
    )
    .map_err(database_error)?;
    Ok(())
}

fn read_op(row: &Row<'_>) -> rusqlite::Result<Operation> {
    let parents: String = row.get(2)?;
    let note = if let Some(text) = row.get::<_, Option<String>>(3)? {
        Some(NoteData {
            text,
            created_ms: row.get(4)?,
            updated_ms: row.get(5)?,
            favorite: row.get(6)?,
            remind_ms: row.get(7)?,
            image: row.get(8)?,
        })
    } else {
        None
    };
    Ok(Operation {
        version: row.get(9)?,
        id: row.get(0)?,
        note_id: row.get(1)?,
        parents: if parents.is_empty() {
            Vec::new()
        } else {
            parents.split(',').map(str::to_owned).collect()
        },
        note,
    })
}

pub fn has_pending(db: &Connection) -> Result<bool> {
    db.query_row("SELECT EXISTS(SELECT 1 FROM fn_sync_ops WHERE pushed=0)", [], |row| row.get(0))
        .map_err(database_error)
}

pub fn pending(db: &Connection, version: u8) -> Result<Vec<Operation>> {
    let mut statement = db
        .prepare(&format!(
            "SELECT {OP_COLUMNS} FROM fn_sync_ops WHERE pushed=0 AND version=?1 ORDER BY seq LIMIT 100"
        ))
        .map_err(database_error)?;
    let results = statement.query_map([version], read_op).map_err(database_error)?;
    results
        .collect::<rusqlite::Result<Vec<_>>>()
        .map_err(database_error)
}

pub fn image_ids(db: &Connection, include_pending: bool) -> Result<BTreeSet<String>> {
    let sql = if include_pending {
        "SELECT image FROM notes WHERE image IS NOT NULL
         UNION SELECT image FROM fn_sync_ops WHERE image IS NOT NULL AND pushed=0"
    } else {
        "SELECT DISTINCT image FROM notes WHERE image IS NOT NULL"
    };
    let mut statement = db.prepare(sql).map_err(database_error)?;
    let rows = statement.query_map([], |row| row.get(0)).map_err(database_error)?;
    rows.collect::<rusqlite::Result<_>>().map_err(database_error)
}

pub fn seen(db: &Connection) -> Result<HashMap<String, String>> {
    let mut statement = db
        .prepare("SELECT file_id,op_id FROM fn_sync_seen")
        .map_err(database_error)?;
    let results = statement
        .query_map([], |row| Ok((row.get(0)?, row.get(1)?)))
        .map_err(database_error)?;
    results
        .collect::<rusqlite::Result<_>>()
        .map_err(database_error)
}

pub fn record_upload(db: &mut Connection, op: &Operation, file_id: &str) -> Result<()> {
    let tx = db.transaction().map_err(database_error)?;
    acknowledge(&tx, &op.id, file_id)?;
    tx.commit().map_err(database_error)
}

fn acknowledge(db: &Connection, op_id: &str, file_id: &str) -> Result<()> {
    db.execute("UPDATE fn_sync_ops SET pushed=1 WHERE id=?1", [op_id])
        .map_err(database_error)?;
    db.execute(
        "INSERT OR REPLACE INTO fn_sync_seen(file_id,op_id) VALUES(?1,?2)",
        [file_id, op_id],
    )
    .map_err(database_error)?;
    Ok(())
}

pub fn apply(db: &mut Connection, changes: &[(String, Operation)]) -> Result<Vec<String>> {
    apply_verified(db, changes, |_| Ok(()))
}

pub fn apply_verified(
    db: &mut Connection,
    changes: &[(String, Operation)],
    verify: impl FnOnce(&Connection) -> Result<()>,
) -> Result<Vec<String>> {
    let tx = db.transaction().map_err(database_error)?;
    let mut touched = BTreeSet::new();
    for (file_id, op) in changes {
        if store_op(&tx, op)? {
            touched.insert(op.note_id.clone());
        }
        acknowledge(&tx, &op.id, file_id)?;
    }
    let mut changed_notes = Vec::new();
    if !touched.is_empty() {
        tx.execute("UPDATE fn_sync_state SET applying=1 WHERE singleton=1", [])
            .map_err(database_error)?;
        while let Some(note_id) = touched.pop_first() {
            if project(&tx, &note_id, &mut touched)? {
                changed_notes.push(note_id);
            }
        }
        tx.execute("UPDATE fn_sync_state SET applying=0 WHERE singleton=1", [])
            .map_err(database_error)?;
    }
    verify(&tx)?;
    tx.commit().map_err(database_error)?;
    Ok(changed_notes)
}

fn store_op(db: &Connection, op: &Operation) -> Result<bool> {
    op.validate()?;
    let existing = db
        .query_row(
            &format!("SELECT {OP_COLUMNS} FROM fn_sync_ops WHERE id=?1"),
            [&op.id],
            read_op,
        )
        .optional()
        .map_err(database_error)?;
    if let Some(existing) = existing {
        return if &existing == op {
            Ok(false)
        } else {
            Err("Conflicting data for the same operation ID".into())
        };
    }
    let note = op.note.as_ref();
    db.execute(
        &format!("INSERT INTO fn_sync_ops({OP_COLUMNS}) VALUES(?1,?2,?3,?4,?5,?6,?7,?8,?9,?10)"),
        params![
            op.id,
            op.note_id,
            op.parents.join(","),
            note.map(|x| &x.text),
            note.map(|x| x.created_ms),
            note.map(|x| x.updated_ms),
            note.map(|x| x.favorite),
            note.and_then(|x| x.remind_ms),
            note.and_then(|x| x.image.as_ref()),
            op.version
        ],
    )
    .map_err(database_error)?;
    Ok(true)
}

fn note_operations(db: &Connection, note_id: &str) -> Result<BTreeMap<String, Operation>> {
    let mut stmt = db
        .prepare(&format!(
            "SELECT {OP_COLUMNS} FROM fn_sync_ops WHERE note_id=?1"
        ))
        .map_err(database_error)?;
    let rows = stmt.query_map([note_id], read_op).map_err(database_error)?;
    rows.map(|row| row.map(|op| (op.id.clone(), op)).map_err(database_error))
        .collect()
}

fn project(db: &Connection, note_id: &str, touched: &mut BTreeSet<String>) -> Result<bool> {
    let operations = note_operations(db, note_id)?;
    if operations.values().map(|op| op.version).collect::<BTreeSet<_>>().len() > 1 {
        return Err("A note has incompatible sync history".into());
    }
    let heads = find_heads(&operations)?;
    db.execute("DELETE FROM fn_sync_heads WHERE note_id=?1", [note_id])
        .map_err(database_error)?;
    for head in &heads {
        db.execute(
            "INSERT INTO fn_sync_heads(note_id,id) VALUES(?1,?2)",
            params![note_id, head],
        )
        .map_err(database_error)?;
    }
    let live: Vec<_> = heads
        .iter()
        .rev()
        .filter_map(|id| {
            let op = &operations[*id];
            op.note.as_ref().map(|note| (op, note))
        })
        .collect();
    let Some((_, winner)) = live.first().copied() else {
        return db
            .execute("DELETE FROM notes WHERE id=?1", [note_id])
            .map(|count| count > 0)
            .map_err(database_error);
    };
    for (op, note) in live.into_iter().skip(1) {
        if !same_content(winner, note) {
            let conflict = op.conflict_copy();
            if store_op(db, &conflict)? {
                touched.insert(conflict.note_id);
            }
        }
    }

    db.execute(
        "INSERT INTO notes(id,text,created_at,updated_at,favorite,remind_at,image) VALUES(?1,?2,?3,?4,?5,?6,?7)
         ON CONFLICT(id) DO UPDATE SET text=excluded.text,created_at=excluded.created_at,updated_at=excluded.updated_at,
           favorite=excluded.favorite,remind_at=excluded.remind_at,image=excluded.image
         WHERE notes.text IS NOT excluded.text OR notes.created_at IS NOT excluded.created_at
           OR notes.updated_at IS NOT excluded.updated_at OR notes.favorite IS NOT excluded.favorite
           OR notes.remind_at IS NOT excluded.remind_at OR notes.image IS NOT excluded.image",
        params![note_id,winner.text,iso(winner.created_ms)?,iso(winner.updated_ms)?,winner.favorite,
            winner.remind_ms.map(iso).transpose()?,winner.image],
    ).map(|count| count > 0).map_err(database_error)
}

fn find_heads(operations: &BTreeMap<String, Operation>) -> Result<BTreeSet<&str>> {
    let mut incoming = HashMap::new();
    let mut children: HashMap<&str, Vec<&str>> = HashMap::new();
    let mut heads: BTreeSet<_> = operations.keys().map(String::as_str).collect();
    let mut roots = VecDeque::new();
    for op in operations.values() {
        let id = op.id.as_str();
        incoming.insert(id, op.parents.len());
        if op.parents.is_empty() {
            roots.push_back(id);
        }
        for parent in &op.parents {
            if !operations.contains_key(parent) {
                return Err("A sync operation is waiting for its parent revision".into());
            }
            children.entry(parent).or_default().push(id);
            heads.remove(parent.as_str());
        }
    }
    let mut visited = 0;
    while let Some(id) = roots.pop_front() {
        visited += 1;
        for child in children.get(id).into_iter().flatten() {
            let count = incoming.get_mut(child).ok_or("Invalid sync graph")?;
            *count -= 1;
            if *count == 0 {
                roots.push_back(child);
            }
        }
    }
    if visited != operations.len() {
        return Err("The sync graph contains a cycle".into());
    }
    Ok(heads)
}

fn iso(ms: i64) -> Result<String> {
    DateTime::<Utc>::from_timestamp_millis(ms)
        .map(|value| value.to_rfc3339_opts(SecondsFormat::Millis, true))
        .ok_or_else(|| "Invalid sync timestamp".into())
}

fn database_error(_: rusqlite::Error) -> String {
    "The local sync journal could not be updated".into()
}

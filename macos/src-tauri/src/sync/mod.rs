mod drive;
mod journal;
mod oauth;
mod protocol;
mod schedule;

use std::{
    collections::{HashMap, HashSet},
    sync::{atomic::Ordering, Arc, Condvar, Mutex},
    time::Instant,
};

use rusqlite::{hooks::Action, Connection};
use serde::Serialize;
use tauri::{AppHandle, Emitter, Manager};

use self::{
    drive::{https_client, Drive, RemoteFile, Storage},
    protocol::{Operation, Result, Vault},
};
use crate::{images::ImageStore, AppState, NOTES_RELOADED_EVENT};

use schedule::{Schedule, Trigger};

pub struct SyncService {
    gate: Mutex<()>,
    error: Mutex<Option<String>>,
    schedule: Arc<(Mutex<Schedule>, Condvar)>,
}

impl Default for SyncService {
    fn default() -> Self {
        Self {
            gate: Mutex::new(()),
            error: Mutex::new(None),
            schedule: Arc::new((Mutex::new(Schedule::new(Instant::now())), Condvar::new())),
        }
    }
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncStatus {
    linked: bool,
    enabled: bool,
    last_success: Option<i64>,
    error: Option<String>,
}

pub fn install(db: &mut Connection) -> Result<()> {
    journal::install(db)
}

pub fn start(app: &AppHandle) {
    let queue = app.state::<SyncService>().schedule.clone();
    if let Ok(db) = app.state::<AppState>().db.lock() {
        let queue = queue.clone();
        db.update_hook(Some(move |action, _: &str, table: &str, _| {
            if action == Action::SQLITE_INSERT && table == "fn_sync_ops" {
                schedule_event(&queue, Schedule::changed);
            }
        }));
    }
    let app = app.clone();
    std::thread::spawn(move || {
        let (schedule, wake) = &*queue;
        loop {
            let trigger = {
                let Ok(mut schedule) = schedule.lock() else { return };
                loop {
                    if app.state::<AppState>().is_quitting.load(Ordering::SeqCst) { return; }
                    let now = Instant::now();
                    if let Some(trigger) = schedule.take(now) { break trigger; }
                    let delay = schedule.next().saturating_duration_since(now);
                    let Ok((next, _)) = wake.wait_timeout(schedule, delay) else { return };
                    schedule = next;
                }
            };
            let _ = run(&app, trigger);
        }
    });
}

fn schedule_event(queue: &(Mutex<Schedule>, Condvar), event: impl FnOnce(&mut Schedule, Instant)) {
    if let Ok(mut schedule) = queue.0.lock() {
        event(&mut schedule, Instant::now());
        queue.1.notify_one();
    }
}

pub fn opened(app: &AppHandle) {
    if let Some(service) = app.try_state::<SyncService>() {
        schedule_event(&service.schedule, Schedule::opened);
    }
}

#[tauri::command]
pub fn sync_status(app: AppHandle) -> Result<SyncStatus> {
    let state = app.state::<AppState>();
    let service = app.state::<SyncService>();
    let status = with_db(&state.db, |db| journal::state(db))?;
    let error = service
        .error
        .lock()
        .map_err(|_| "Sync status unavailable")?
        .clone();
    Ok(SyncStatus {
        linked: status.vault.is_some(),
        enabled: status.enabled,
        last_success: status.last_success,
        error,
    })
}

#[tauri::command]
pub async fn sync_setup(
    app: AppHandle,
    window: tauri::WebviewWindow,
    mode: String,
    key: Option<String>,
) -> Result<()> {
    require_settings_window(&window)?;
    let setup_app = app.clone();
    blocking(move || {
        let app = setup_app;
        let state = app.state::<AppState>();
        let service = app.state::<SyncService>();
        let _guard = service.gate.lock().map_err(|_| "Sync is unavailable")?;
        let configured = with_db(&state.db, |db| journal::state(db))?.vault;
        let vault = match (mode.as_str(), configured.as_deref()) {
            ("new", None) => Vault::new()?,
            ("join", None) => Vault::parse(key.as_deref().ok_or("Enter a recovery key")?)?,
            ("reconnect", Some(id)) => read_vault(&app, id)?,
            _ => return Err("This database is already linked or setup is incomplete".into()),
        };
        let http = https_client()?;
        let (token, refresh) = oauth::authorize(&http, crate::current_language(&app))?;
        let drive = Drive::new(http, token);
        if mode == "new" {
            let marker = vault.marker();
            let name = format!("{}{}", vault.prefix(), marker.id);
            drive.upload(&name, &vault.encrypt(&marker)?)?;
        } else {
            let files = drive.list(&vault.prefix())?;
            verify_marker(&drive, &vault, &files)?;
        }
        store_secret(&app, "vault", &vault.recovery_key())?;
        store_secret(&app, "refresh", &refresh)?;
        with_db(&state.db, |db| journal::enable(db, &vault.id))?;
        set_error(&service, None);
        Ok(())
    })
    .await?;
    sync_now(app).await
}

#[tauri::command]
pub async fn sync_set_enabled(app: AppHandle, enabled: bool) -> Result<()> {
    blocking(move || {
        let state = app.state::<AppState>();
        let service = app.state::<SyncService>();
        let _guard = service.gate.lock().map_err(|_| "Sync is unavailable")?;
        with_db(&state.db, |db| {
            if enabled {
                let id = journal::state(db)?.vault.ok_or("Set up sync first")?;
                journal::enable(db, &id)
            } else {
                journal::disable(db)
            }
        })?;
        if enabled {
            schedule_event(&service.schedule, |schedule, now| {
                schedule.reset(now);
                schedule.opened(now);
                schedule.changed(now);
            });
        } else {
            schedule_event(&service.schedule, Schedule::reset);
        }
        set_error(&service, None);
        Ok(())
    })
    .await
}

#[tauri::command]
pub async fn sync_recovery_key(app: AppHandle, window: tauri::WebviewWindow) -> Result<String> {
    require_settings_window(&window)?;
    blocking(move || {
        let state = app.state::<AppState>();
        let id = with_db(&state.db, |db| journal::state(db))?
            .vault
            .ok_or("Set up sync first")?;
        Ok(read_vault(&app, &id)?.recovery_key())
    })
    .await
}

#[tauri::command]
pub async fn sync_now(app: AppHandle) -> Result<()> {
    blocking(move || run(&app, Trigger::Manual)).await
}

async fn blocking<T: Send + 'static>(
    task: impl FnOnce() -> Result<T> + Send + 'static,
) -> Result<T> {
    tauri::async_runtime::spawn_blocking(task)
        .await
        .map_err(|_| "Sync task could not finish")?
}

fn require_settings_window(window: &tauri::WebviewWindow) -> Result<()> {
    if window.label() != crate::SETTINGS_WINDOW {
        return Err("Open Sync settings to manage the recovery key".into());
    }
    Ok(())
}

fn run(app: &AppHandle, trigger: Trigger) -> Result<()> {
    let service = app.state::<SyncService>();
    let _guard = service.gate.lock().map_err(|_| "Sync is unavailable")?;
    let state = app.state::<AppState>();
    let status = with_db(&state.db, |db| journal::state(db))?;
    if !status.enabled || state.is_quitting.load(Ordering::SeqCst) {
        schedule_event(&service.schedule, Schedule::reset);
        return Ok(());
    }

    let age = status.last_success
        .map(|at| chrono::Utc::now().timestamp_millis().saturating_sub(at))
        .filter(|&ms| ms >= 0);
    let required = match trigger {
        // The hook can see remote or rolled-back writes. Check the committed
        // outbox under the database lock before contacting Drive.
        Trigger::Dirty => with_db(&state.db, |db| journal::has_pending(db))?,
        Trigger::Open => age.map_or(true, |ms| ms > 60_000),
        Trigger::Periodic | Trigger::Retry => age.map_or(true, |ms| ms >= 4_000),
        Trigger::Manual => true,
    };
    if !required { return Ok(()); }
    if trigger != Trigger::Manual && service.schedule.0.lock().is_ok_and(|schedule| schedule.backed_off(Instant::now())) {
        return Ok(());
    }

    let result: Result<()> = (|| {
        let id = status.vault.ok_or("Set up sync first")?;
        let vault = read_vault(app, &id)?;
        let http = https_client()?;
        let refresh = read_secret(app, "refresh")?;
        let token = oauth::refresh(&http, &refresh)?;
        let drive = Drive::new(http, token);
        transfer(&state.db, &drive, &vault, Some(&state.images), |changed| {
            if let Ok(mut pending) = state.reminder_notify_pending_clear.lock() {
                for id in changed {
                    pending.remove(id);
                }
            }
            let _ = app.emit(NOTES_RELOADED_EVENT, ());
        })
    })();
    let more = result.is_ok() && with_db(&state.db, |db| journal::has_pending(db)).unwrap_or(false);
    schedule_event(&service.schedule, |schedule, now| schedule.finished(now, result.is_ok(), more));
    set_error(&service, result.as_ref().err().cloned());
    let _ = app.emit("sync-status-changed", ());
    result
}

fn transfer(
    db: &Mutex<Connection>,
    storage: &dyn Storage,
    vault: &Vault,
    images: Option<&ImageStore>,
    mut on_changed: impl FnMut(&[String]),
) -> Result<()> {
    let known = with_db(db, |db| journal::seen(db))?;
    let prefix = vault.prefix();
    let files = storage.list(&prefix)?;
    let marker = verify_marker(storage, vault, &files)?;
    let text_changes = download_operations(storage, vault, &known, &prefix, files.into_iter().filter(|file| file.name != marker))?;
    let changed = with_db(db, |db| journal::apply(db, &text_changes))?;
    if !changed.is_empty() {
        on_changed(&changed);
    }
    for op in with_db(db, |db| journal::pending(db, 1))? {
        upload_operation(db, storage, vault, &op)?;
    }

    if let Some(images) = images {
        let prefix = vault.image_prefix();
        let changes = download_operations(storage, vault, &known, &prefix, storage.list(&prefix)?)?;
        let mut blobs = None;
        let mut missing = Vec::new();
        let apply = |db: &mut Connection, missing: &mut Vec<String>| {
            journal::apply_verified(db, &changes, |projected| {
                *missing = journal::image_ids(projected, false)?.into_iter()
                    .filter(|id| !images.contains(id)).collect();
                if missing.is_empty() { Ok(()) } else { Err("Images pending".into()) }
            })
        };
        let mut result = with_db(db, |db| apply(db, &mut missing));
        if !missing.is_empty() {
            let entries = storage.list(&vault.blob_prefix())?;
            for id in &missing {
                let data = download_image(storage, vault, &entries, id)?;
                with_db(db, |_| images.install(&data, Some(id)))?;
            }
            blobs = Some(entries);
            result = with_db(db, |db| apply(db, &mut missing));
        }
        let changed = result?;
        if !changed.is_empty() {
            on_changed(&changed);
        }

        let mut verified = HashSet::new();
        for op in with_db(db, |db| journal::pending(db, 2))? {
            if let Some(image) = op.note.as_ref().and_then(|note| note.image.as_ref()) {
                if verified.insert(image.clone()) {
                    if blobs.is_none() {
                        blobs = Some(storage.list(&vault.blob_prefix())?);
                    }
                    let entries = blobs.as_deref().unwrap_or_default();
                    let name = vault.blob_name(image);
                    if !entries.iter().any(|entry| entry.name == name) {
                        let data = images.bytes(image)?;
                        storage.upload(&name, &vault.encrypt_image(image, &data)?)?;
                    } else {
                        // A previous upload may have succeeded before its response was lost.
                        download_image(storage, vault, entries, image)?;
                    }
                }
            }
            upload_operation(db, storage, vault, &op)?;
        }
    }

    with_db(db, |db| journal::record_success(db))
}

fn download_operations(
    storage: &dyn Storage,
    vault: &Vault,
    known: &HashMap<String, String>,
    prefix: &str,
    files: impl IntoIterator<Item = RemoteFile>,
) -> Result<Vec<(String, Operation)>> {
    let mut downloaded = Vec::new();
    let mut ids = HashMap::new();
    for file in files {
        let expected = file.name.strip_prefix(prefix).ok_or("Unexpected sync filename")?;
        if let Some(first) = ids.insert(file.id.clone(), expected.to_owned()) {
            if first != expected {
                return Err("Conflicting Drive file metadata".into());
            }
            continue;
        }
        if known.get(&file.id).is_some_and(|id| id == expected) {
            continue;
        }
        let document = storage.download(&file)?;
        downloaded.push((file.id, vault.decrypt(&file.name, &document)?));
    }
    Ok(downloaded)
}

fn download_image(storage: &dyn Storage, vault: &Vault, entries: &[RemoteFile], image: &str) -> Result<Vec<u8>> {
    let name = vault.blob_name(image);
    let mut error = "An image is waiting for its encrypted original".to_owned();
    for file in entries.iter().filter(|file| file.name == name) {
        match storage.download(file).and_then(|data| vault.decrypt_image(image, &name, &data)) {
            Ok(data) => return Ok(data),
            Err(failure) => error = failure,
        }
    }
    Err(error)
}

fn upload_operation(db: &Mutex<Connection>, storage: &dyn Storage, vault: &Vault, op: &Operation) -> Result<()> {
    let file_id = storage.upload(&vault.operation_name(op), &vault.encrypt(op)?)?;
    with_db(db, |db| journal::record_upload(db, op, &file_id))
}

pub fn collect_images(state: &AppState) -> Result<()> {
    with_db(&state.db, |db| {
        let mut keep: HashSet<_> = journal::image_ids(db, true)?.into_iter().collect();
        let undo = state.deleted_batch.lock().map_err(|_| "Undo is unavailable")?;
        if let Some(notes) = undo.as_ref() {
            keep.extend(notes.iter().filter_map(|note| note.image.clone()));
        }
        state.images.collect(&keep)
    })
}

fn verify_marker(storage: &dyn Storage, vault: &Vault, files: &[RemoteFile]) -> Result<String> {
    let marker = vault.marker();
    let name = format!("{}{}", vault.prefix(), marker.id);
    let file = files.iter().find(|file| file.name == name).ok_or(
        "No matching sync vault in this Google account. Check the recovery key and account.",
    )?;
    if vault.decrypt(&name, &storage.download(file)?)? != marker {
        return Err("Could not verify the remote sync vault".into());
    }
    Ok(name)
}

fn with_db<T>(
    db: &Mutex<Connection>,
    action: impl FnOnce(&mut Connection) -> Result<T>,
) -> Result<T> {
    let mut db = db.lock().map_err(|_| "Sync database unavailable")?;
    action(&mut db)
}

fn set_error(service: &SyncService, message: Option<String>) {
    if let Ok(mut value) = service.error.lock() {
        *value = message;
    }
}

fn read_vault(app: &AppHandle, id: &str) -> Result<Vault> {
    let key = read_secret(app, "vault")?;
    let vault = Vault::parse(&key)?;
    if vault.id != id {
        return Err("Recovery key does not match the local sync journal".into());
    }
    Ok(vault)
}

#[cfg(target_os = "macos")]
fn store_secret(app: &AppHandle, name: &str, value: &str) -> Result<()> {
    security_framework::passwords::set_generic_password(
        &format!("{}.sync", app.config().identifier),
        name,
        value.as_bytes(),
    )
    .map_err(|_| "Could not save credentials in the macOS Keychain".into())
}

#[cfg(target_os = "macos")]
fn read_secret(app: &AppHandle, name: &str) -> Result<String> {
    let bytes = security_framework::passwords::get_generic_password(
        &format!("{}.sync", app.config().identifier),
        name,
    )
    .map_err(|_| "Sync credentials unavailable in the macOS Keychain")?;
    String::from_utf8(bytes).map_err(|_| "Invalid sync Keychain record".into())
}

#[cfg(not(target_os = "macos"))]
fn store_secret(_: &AppHandle, _: &str, _: &str) -> Result<()> {
    Err("Sync credentials require macOS Keychain".into())
}

#[cfg(not(target_os = "macos"))]
fn read_secret(_: &AppHandle, _: &str) -> Result<String> {
    Err("Sync credentials require macOS Keychain".into())
}

#[cfg(test)]
mod tests;

mod drive;
mod journal;
mod oauth;
mod protocol;

use std::{
    collections::HashMap,
    sync::{atomic::Ordering, Mutex},
    time::Duration,
};

use rusqlite::Connection;
use serde::Serialize;
use tauri::{AppHandle, Emitter, Manager};

use self::{
    drive::{https_client, Drive, RemoteFile, Storage},
    protocol::{Operation, Result, Vault},
};
use crate::{AppState, NOTES_RELOADED_EVENT};

const INTERVAL: Duration = Duration::from_secs(90);

#[derive(Default)]
pub struct SyncService {
    gate: Mutex<()>,
    error: Mutex<Option<String>>,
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
    let app = app.clone();
    std::thread::spawn(move || loop {
        let state = app.state::<AppState>();
        if state.is_quitting.load(Ordering::SeqCst) {
            break;
        }
        if with_db(&state.db, |db| journal::state(db)).is_ok_and(|value| value.enabled) {
            let _ = run(&app);
        }
        std::thread::sleep(INTERVAL);
    });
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
    blocking(move || run(&app)).await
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

fn run(app: &AppHandle) -> Result<()> {
    let service = app.state::<SyncService>();
    let _guard = service.gate.lock().map_err(|_| "Sync is unavailable")?;
    let state = app.state::<AppState>();
    let status = with_db(&state.db, |db| journal::state(db))?;
    if !status.enabled || state.is_quitting.load(Ordering::SeqCst) {
        return Ok(());
    }

    let result: Result<()> = (|| {
        let id = status.vault.ok_or("Set up sync first")?;
        let vault = read_vault(app, &id)?;
        let http = https_client()?;
        let refresh = read_secret(app, "refresh")?;
        let token = oauth::refresh(&http, &refresh)?;
        let drive = Drive::new(http, token);
        transfer(&state.db, &drive, &vault, |changed| {
            if let Ok(mut pending) = state.reminder_notify_pending_clear.lock() {
                for id in changed {
                    pending.remove(id);
                }
            }
            let _ = app.emit(NOTES_RELOADED_EVENT, ());
        })
    })();
    set_error(&service, result.as_ref().err().cloned());
    let _ = app.emit("sync-status-changed", ());
    result
}

fn transfer(
    db: &Mutex<Connection>,
    storage: &dyn Storage,
    vault: &Vault,
    on_changed: impl FnOnce(&[String]),
) -> Result<()> {
    let known = with_db(db, |db| journal::seen(db))?;
    let files = storage.list(&vault.prefix())?;
    let marker_name = verify_marker(storage, vault, &files)?;
    let mut downloaded: Vec<(String, Operation)> = Vec::new();
    let prefix = vault.prefix();
    let mut ids = HashMap::new();
    for file in files.iter().filter(|file| file.name != marker_name) {
        let expected = file
            .name
            .strip_prefix(&prefix)
            .ok_or("Unexpected sync filename")?;
        if let Some(first) = ids.insert(&file.id, expected) {
            if first != expected {
                return Err("Conflicting Drive file metadata".into());
            }
            continue;
        }
        if known.get(&file.id).is_some_and(|id| id == expected) {
            continue;
        }
        let document = storage.download(file)?;
        downloaded.push((file.id.clone(), vault.decrypt(&file.name, &document)?));
    }
    let changed = with_db(db, |db| journal::apply(db, &downloaded))?;
    if !changed.is_empty() {
        on_changed(&changed);
    }
    for op in with_db(db, |db| journal::pending(db))? {
        let name = format!("{prefix}{}", op.id);
        let document = vault.encrypt(&op)?;
        let file_id = storage.upload(&name, &document)?;
        with_db(db, |db| journal::record_upload(db, &op, &file_id))?;
    }
    with_db(db, |db| journal::record_success(db))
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

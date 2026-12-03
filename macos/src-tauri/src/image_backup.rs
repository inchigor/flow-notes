use std::{
    collections::BTreeSet,
    fs::{self, File, OpenOptions},
    io::{Read, Write},
    os::unix::fs::OpenOptionsExt,
    path::Path,
};

use tauri::{AppHandle, Manager};
use uuid::Uuid;
use zip::{write::SimpleFileOptions, ZipArchive, ZipWriter};

use crate::{
    build_automatic_backup, current_language, default_backup_file_name, i18n,
    images::{self, ImageStore, MAX_IMAGE},
    validate_backup_notes, AppState, AutomaticBackupFile, BackupNote, ExportResult,
    AUTOMATIC_BACKUP_FORMAT,
};

const METADATA: &str = "notes.json";
const MAX_METADATA: u64 = 32 * 1024 * 1024;

pub fn is_zip(path: &Path) -> Result<bool, String> {
    let mut signature = [0; 4];
    match File::open(path)
        .map_err(backup_error)?
        .read_exact(&mut signature)
    {
        Ok(()) => Ok(&signature == b"PK\x03\x04"),
        Err(error) if error.kind() == std::io::ErrorKind::UnexpectedEof => Ok(false),
        Err(error) => Err(backup_error(error)),
    }
}

pub fn write(
    path: &Path,
    mut backup: AutomaticBackupFile,
    images: &ImageStore,
) -> Result<usize, String> {
    backup.version = 2;
    let metadata = serde_json::to_vec(&backup).map_err(backup_error)?;
    if metadata.len() as u64 > MAX_METADATA {
        return Err("Backup metadata is too large".into());
    }
    let temp = path.with_extension(format!("part-{}", Uuid::new_v4()));
    let result = (|| {
        let file = OpenOptions::new()
            .create_new(true)
            .write(true)
            .mode(0o600)
            .open(&temp)
            .map_err(backup_error)?;
        let mut archive = ZipWriter::new(file);
        let options =
            SimpleFileOptions::default().compression_method(zip::CompressionMethod::Stored);
        archive
            .start_file(METADATA, options)
            .map_err(backup_error)?;
        archive.write_all(&metadata).map_err(backup_error)?;
        for id in image_ids(&backup.notes) {
            let data = images.bytes(id)?;
            archive
                .start_file(format!("images/{id}"), options)
                .map_err(backup_error)?;
            archive.write_all(&data).map_err(backup_error)?;
        }
        archive
            .finish()
            .map_err(backup_error)?
            .sync_all()
            .map_err(backup_error)?;
        fs::rename(&temp, path).map_err(backup_error)?;
        Ok(backup.notes.len())
    })();
    if result.is_err() {
        let _ = fs::remove_file(&temp);
    }
    result
}

pub fn read(path: &Path, images: &ImageStore) -> Result<Vec<BackupNote>, String> {
    let mut archive =
        ZipArchive::new(File::open(path).map_err(backup_error)?).map_err(backup_error)?;
    let backup: AutomaticBackupFile = {
        let meta = archive.by_index(0).map_err(backup_error)?;
        if meta.name() != METADATA || meta.size() > MAX_METADATA {
            return Err("Invalid backup metadata".into());
        }
        let mut content = Vec::new();
        meta.take(MAX_METADATA + 1)
            .read_to_end(&mut content)
            .map_err(backup_error)?;
        if content.len() as u64 > MAX_METADATA {
            return Err("Backup metadata is too large".into());
        }
        serde_json::from_slice(&content).map_err(backup_error)?
    };
    if backup.version != 2 || backup.format != AUTOMATIC_BACKUP_FORMAT {
        return Err("Invalid backup format".into());
    }
    validate_backup_notes(&backup.notes, true)?;
    let mut ids = image_ids(&backup.notes);
    if archive.len() != ids.len() + 1 {
        return Err("Backup has missing or unexpected images".into());
    }
    for index in 1..archive.len() {
        let entry = archive.by_index(index).map_err(backup_error)?;
        let id = entry
            .name()
            .strip_prefix("images/")
            .filter(|id| images::valid_id(id))
            .ok_or("Invalid backup image path")?
            .to_owned();
        if !ids.remove(id.as_str()) || entry.size() > MAX_IMAGE as u64 {
            return Err("Invalid backup image".into());
        }
        let mut data = Vec::new();
        entry
            .take((MAX_IMAGE + 1) as u64)
            .read_to_end(&mut data)
            .map_err(backup_error)?;
        images.install(&data, Some(&id))?;
    }
    Ok(backup.notes)
}

fn image_ids(notes: &[BackupNote]) -> BTreeSet<&str> {
    notes
        .iter()
        .filter_map(|note| note.image.as_deref())
        .collect()
}

fn backup_error(error: impl std::fmt::Display) -> String {
    format!("Could not read or write the image backup: {error}")
}

#[tauri::command]
pub async fn export_image_backup(app: AppHandle) -> Result<ExportResult, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let name = default_backup_file_name().replace(".json", ".zip");
        let Some(path) = rfd::FileDialog::new()
            .set_title(i18n::text(
                current_language(&app),
                "Export backup with images",
            ))
            .add_filter("ZIP", &["zip"])
            .set_file_name(name)
            .save_file()
        else {
            return Ok(ExportResult {
                exported: false,
                count: 0,
                path: None,
            });
        };
        let state = app.state::<AppState>();
        let db = state.db.lock().map_err(|_| "Notes database unavailable")?;
        let count = write(&path, build_automatic_backup(&db)?, &state.images)?;
        Ok(ExportResult {
            exported: true,
            count,
            path: Some(path.display().to_string()),
        })
    })
    .await
    .map_err(|_| "Could not export notes")?
}

#[cfg(test)]
mod tests {
    use super::*;
    use rusqlite::Connection;
    use std::time::{Duration, SystemTime};

    const PHOTO: &[u8] = include_bytes!("../../../shared/fixtures/photo.png");

    #[test]
    fn backup_round_trip_preserves_original_and_legacy_export() {
        let root = std::env::temp_dir().join(format!("flow-notes-image-backup-{}", Uuid::new_v4()));
        let images = ImageStore::new(&root).unwrap();
        let db = Connection::open_in_memory().unwrap();
        crate::create_schema(&db).unwrap();
        let image = images.install(PHOTO, None).unwrap();
        let photo = crate::insert_note(&db, "", true, None, Some(image.clone())).unwrap();
        crate::insert_note(&db, "Legacy text", false, None, None).unwrap();

        let path = root.join("notes.zip");
        assert_eq!(
            write(&path, build_automatic_backup(&db).unwrap(), &images).unwrap(),
            2
        );
        let mut next = Connection::open_in_memory().unwrap();
        crate::create_schema(&next).unwrap();
        let next_images = ImageStore::new(&root.join("restored")).unwrap();
        let restored = read(&path, &next_images).unwrap();
        assert_eq!(next_images.bytes(&image).unwrap(), PHOTO);
        assert_eq!(
            crate::import_backup_notes(&mut next, restored)
                .unwrap()
                .added,
            2
        );
        let restored = crate::select_note(&next, &photo.id).unwrap().unwrap();
        assert!(restored.favorite && restored.text.is_empty());
        assert_eq!(restored.image.as_deref(), Some(image.as_str()));

        let legacy = root.join("notes.json");
        assert_eq!(crate::export_notes_to_path(&db, &legacy).unwrap(), 1);
        assert_eq!(
            crate::import_notes_from_path(&mut next, &legacy)
                .unwrap()
                .skipped,
            1
        );

        let shared = root.join("shared.zip");
        fs::write(
            &shared,
            include_bytes!("../../../shared/fixtures/photo-backup.zip"),
        )
        .unwrap();
        let shared_notes = read(&shared, &next_images).unwrap();
        assert_eq!(shared_notes[0].id, "synthetic-photo");
        assert_eq!(shared_notes[0].image.as_deref(), Some(image.as_str()));

        let damaged = root.join("damaged.zip");
        let mut bytes = fs::read(&path).unwrap();
        let offset = bytes
            .windows(PHOTO.len())
            .position(|candidate| candidate == PHOTO)
            .unwrap();
        bytes[offset + 100] ^= 1;
        fs::write(&damaged, bytes).unwrap();
        assert!(read(&damaged, &next_images).is_err());

        let original = next_images.original(&image).unwrap();
        File::open(&original)
            .unwrap()
            .set_modified(SystemTime::now() - Duration::from_secs(8 * 86400))
            .unwrap();
        next_images.collect(&[image.clone()].into()).unwrap();
        assert!(original.exists());
        next_images.collect(&Default::default()).unwrap();
        assert!(!original.exists());
        fs::remove_dir_all(root).unwrap();
    }
}

use std::{
    ffi::CString,
    fs::{self, File, OpenOptions},
    io::{self, Read, Write},
    os::unix::{
        ffi::OsStrExt,
        fs::{DirBuilderExt, OpenOptionsExt},
    },
    path::{Path, PathBuf},
    sync::atomic::{AtomicBool, Ordering},
    time::{Duration, SystemTime},
};

use sha2::{Digest, Sha256};
use tauri::{
    ipc::{Request, Response},
    AppHandle, Emitter, Manager,
};
use uuid::Uuid;

use crate::{AppState, Note};

pub const MAX_IMAGE: usize = 24 * 1024 * 1024;
const GRACE: Duration = Duration::from_secs(7 * 24 * 60 * 60);
const THUMB_PIXELS: i32 = 360;

extern "C" {
    fn fn_image_thumbnail(
        input: *const std::ffi::c_char,
        output: *const std::ffi::c_char,
        pixels: i32,
    ) -> i32;
    fn fn_image_clipboard(output: *const std::ffi::c_char) -> i32;
}

pub fn valid_id(id: &str) -> bool {
    id.len() == 64
        && id
            .bytes()
            .all(|b| b.is_ascii_digit() || matches!(b, b'a'..=b'f'))
}

pub fn digest(data: &[u8]) -> String {
    format!("{:x}", Sha256::digest(data))
}

pub struct ImageStore {
    dir: PathBuf,
}

impl ImageStore {
    pub fn new(parent: &Path) -> Result<Self, String> {
        let dir = parent.join("images");
        fs::DirBuilder::new()
            .mode(0o700)
            .recursive(true)
            .create(&dir)
            .map_err(io_error)?;
        Ok(Self { dir })
    }

    pub fn original(&self, id: &str) -> Result<PathBuf, String> {
        if !valid_id(id) {
            return Err("Invalid image identifier".into());
        }
        Ok(self.dir.join(id))
    }

    pub fn contains(&self, id: &str) -> bool {
        self.original(id).is_ok_and(|path| path.is_file())
    }

    pub fn install(&self, data: &[u8], expected: Option<&str>) -> Result<String, String> {
        if data.is_empty() || data.len() > MAX_IMAGE {
            return Err("Invalid image size".into());
        }
        let id = digest(data);
        if expected.is_some_and(|expected| expected != id) {
            return Err("Image checksum differs".into());
        }
        let original = self.original(&id)?;
        if original.is_file() && self.matches(&id) {
            return Ok(id);
        }

        let temp = self.temporary();
        let thumb = self.temporary();
        let mut file = private_file(&temp.0)?;
        file.write_all(data)
            .and_then(|_| file.sync_all())
            .map_err(io_error)?;
        thumbnail(&temp.0, &thumb.0, THUMB_PIXELS)?;
        fs::rename(&thumb.0, self.dir.join(format!("{id}.png"))).map_err(io_error)?;
        fs::rename(&temp.0, original).map_err(io_error)?;
        File::open(&self.dir)
            .and_then(|dir| dir.sync_all())
            .map_err(io_error)?;
        Ok(id)
    }

    pub fn bytes(&self, id: &str) -> Result<Vec<u8>, String> {
        let data = read_limited(&self.original(id)?)?;
        if digest(&data) != id {
            return Err("Image checksum differs".into());
        }
        Ok(data)
    }

    pub fn matches(&self, id: &str) -> bool {
        self.bytes(id).is_ok()
    }

    fn preview(&self, id: &str, full: bool) -> Result<Vec<u8>, String> {
        let original = self.original(id)?;
        if full {
            // Convert formats with limited WebKit support to a screen-sized PNG.
            let data = self.bytes(id)?;
            if data.starts_with(b"\x89PNG\r\n\x1a\n")
                || data.starts_with(&[0xFF, 0xD8])
                || data.starts_with(b"GIF")
                || data.starts_with(b"RIFF")
                || data.starts_with(b"BM")
            {
                return Ok(data);
            }
            let tmp = self.temporary();
            thumbnail(&original, &tmp.0, 2160)?;
            return read_limited(&tmp.0);
        }
        let cached = self.dir.join(format!("{id}.png"));
        if !cached.is_file() {
            let tmp = self.temporary();
            thumbnail(&original, &tmp.0, THUMB_PIXELS)?;
            fs::rename(&tmp.0, &cached).map_err(io_error)?;
        }
        read_limited(&cached)
    }

    pub fn collect(&self, keep: &std::collections::HashSet<String>) -> Result<(), String> {
        for entry in fs::read_dir(&self.dir).map_err(io_error)? {
            let entry = entry.map_err(io_error)?;
            let name = entry.file_name();
            let Some(name) = name.to_str() else { continue };
            let id = name.strip_suffix(".png").unwrap_or(name);
            let staged = name
                .strip_prefix(".part-")
                .is_some_and(|value| Uuid::parse_str(value).is_ok());
            if (!staged && (!valid_id(id) || keep.contains(id)))
                || !entry.file_type().map_err(io_error)?.is_file()
            {
                continue;
            }
            let modified = entry
                .metadata()
                .and_then(|value| value.modified())
                .map_err(io_error)?;
            if SystemTime::now()
                .duration_since(modified)
                .is_ok_and(|age| age >= GRACE)
            {
                fs::remove_file(entry.path()).map_err(io_error)?;
            }
        }
        Ok(())
    }

    fn temporary(&self) -> TempPath {
        TempPath(self.dir.join(format!(".part-{}", Uuid::new_v4())))
    }
}

struct TempPath(PathBuf);

impl Drop for TempPath {
    fn drop(&mut self) {
        let _ = fs::remove_file(&self.0);
    }
}

fn private_file(path: &Path) -> Result<File, String> {
    OpenOptions::new()
        .write(true)
        .create_new(true)
        .mode(0o600)
        .open(path)
        .map_err(io_error)
}

fn read_limited(path: &Path) -> Result<Vec<u8>, String> {
    let mut bytes = Vec::new();
    File::open(path)
        .map_err(io_error)?
        .take((MAX_IMAGE + 1) as u64)
        .read_to_end(&mut bytes)
        .map_err(io_error)?;
    if bytes.is_empty() || bytes.len() > MAX_IMAGE {
        return Err("Invalid image size".into());
    }
    Ok(bytes)
}

fn thumbnail(input: &Path, output: &Path, pixels: i32) -> Result<(), String> {
    let input = path_string(input)?;
    let output_arg = path_string(output)?;
    private_file(output)?;
    if unsafe { fn_image_thumbnail(input.as_ptr(), output_arg.as_ptr(), pixels) } == 0 {
        return Err("Could not decode this image".into());
    }
    Ok(())
}

fn path_string(path: &Path) -> Result<CString, String> {
    CString::new(path.as_os_str().as_bytes()).map_err(|_| "Invalid image path".into())
}

fn io_error(error: io::Error) -> String {
    format!("Could not access note images: {:?}", error.kind())
}

#[tauri::command]
pub async fn create_image_note(app: AppHandle, request: Request<'_>) -> Result<Note, String> {
    let tauri::ipc::InvokeBody::Raw(data) = request.body() else {
        return Err("Expected image bytes".into());
    };
    let length = data.get(..4).ok_or("Invalid image comment")?;
    let end = 4usize
        .checked_add(
            u32::from_be_bytes(length.try_into().map_err(|_| "Invalid image comment")?) as usize,
        )
        .ok_or("Invalid image comment")?;
    let text = std::str::from_utf8(data.get(4..end).ok_or("Invalid image comment")?)
        .map_err(|_| "Invalid image comment")?
        .to_owned();
    let data = &data[end..];
    if data.is_empty() || data.len() > MAX_IMAGE {
        return Err("Invalid image size".into());
    }
    let data = data.to_owned();
    tauri::async_runtime::spawn_blocking(move || {
        save_image_note(&app, &app.state::<AppState>(), &text, &data)
    })
    .await
    .map_err(|_| "Could not save this image")?
}

fn save_image_note(
    app: &AppHandle,
    state: &AppState,
    text: &str,
    data: &[u8],
) -> Result<Note, String> {
    let db = state.db.lock().map_err(|_| "Notes database unavailable")?;
    let image = state.images.install(data, None)?;
    let note = crate::insert_note(&db, text, false, None, Some(image))?;
    let _ = app.emit(crate::NOTES_CHANGED_EVENT, &note);
    Ok(note)
}

struct PickerGuard<'a>(&'a AtomicBool);

impl Drop for PickerGuard<'_> {
    fn drop(&mut self) {
        self.0.store(false, Ordering::SeqCst);
    }
}

#[tauri::command]
pub async fn pick_image_note(app: AppHandle, text: String) -> Result<Option<Note>, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let state = app.state::<AppState>();
        if state.image_picker_open.swap(true, Ordering::SeqCst) {
            return Ok(None);
        }
        let _guard = PickerGuard(&state.image_picker_open);
        let path = rfd::FileDialog::new()
            .set_title(crate::i18n::text(
                crate::current_language(&app),
                "Choose image",
            ))
            .add_filter(
                "Images",
                &["jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp"],
            )
            .pick_file();
        let Some(path) = path else {
            return Ok(None);
        };
        let data = read_limited(&path)?;
        save_image_note(&app, &state, &text, &data).map(Some)
    })
    .await
    .map_err(|_| "Could not choose an image")?
}

#[tauri::command]
pub async fn paste_image_note(app: AppHandle, text: String) -> Result<Option<Note>, String> {
    let temp = app.state::<AppState>().images.temporary();
    let path = path_string(&temp.0)?;
    private_file(&temp.0)?;
    let (sender, receiver) = std::sync::mpsc::sync_channel(1);
    app.run_on_main_thread(move || {
        let result = unsafe { fn_image_clipboard(path.as_ptr()) };
        let _ = sender.send(result);
    })
    .map_err(|_| "Could not read the clipboard")?;
    let result = tauri::async_runtime::spawn_blocking(move || {
        match receiver
            .recv()
            .map_err(|_| "Could not read the clipboard")?
        {
            0 => Ok(None),
            1 => {
                let bytes = read_limited(&temp.0)?;
                save_image_note(&app, &app.state::<AppState>(), &text, &bytes).map(Some)
            }
            _ => Err("Could not read the clipboard image".into()),
        }
    })
    .await
    .map_err(|_| "Could not read the clipboard")?;
    result
}

#[tauri::command]
pub async fn note_image(app: AppHandle, id: String, full: bool) -> Result<Response, String> {
    tauri::async_runtime::spawn_blocking(move || {
        app.state::<AppState>()
            .images
            .preview(&id, full)
            .map(Response::new)
    })
    .await
    .map_err(|_| "Could not load note image")?
}

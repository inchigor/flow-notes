# macOS changelog

## 2.2.4 - 2026-12-19

- New app icon: a mint "Cascade" mark of three folded message strokes, used by the app, the Dock, and the website.
- Backup import rejects files over 32 MiB, invalid timestamps, and a favorite value other than 0 or 1, matching Android.
- Checklist markers inside fenced code blocks are treated as plain text.

## 2.2.3 - 2026-12-19

- About now includes Star on GitHub and Support development links next to the existing project links.

## 2.2.2 - 2026-12-09

- Checklists inside notes: `- [ ]` lines render as tickable checkboxes in the timeline, composer, and Quick Capture. Enter adds the next item, and Enter on an empty item ends the list. The note keeps its plain-text format, so JSON/ZIP backups and sync stay compatible with older versions.

## 2.2.1 - 2026-12-08

- Added a Copy action to each note to copy its text.
- Rename a tag from the Tags list to update it in every note at once.

## 2.2.0 - 2026-12-05

- Added Light, Dark, and System themes. The system theme follows macOS without a restart.
- Added hashtags in note text, clickable tag filters, and tag autocomplete in the composer and Quick Capture.
- Added quick filters for photos, reminders, and tags, plus a jump-to-date picker. Filters and search can be combined.
- Hashtags that follow links keep the same accent highlight as other tags.
- Removed a duplicate `#` that could appear before highlighted hashtags.

## 2.1.1 - 2026-12-03

- About in Settings shows the installed version, an offline English and Russian guide, project and privacy links, and a manual version check for this platform.
- Enabled sync starts about four seconds after a local change, combines consecutive changes, and checks when the app returns after 60 seconds without a successful sync. Network retries back off.

## 2.1.0

- Photo notes support optional captions, previews, favorites, reminders, deletion, and Undo. Paste, drop, or pick images in the timeline and Quick Capture.
- Encrypted Google Drive sync exchanges photos between image-capable clients. Text notes continue to sync with 2.0.0.
- Export and restore ZIP backups with original images.

## 2.0.0 - 2026-12-02

- Optional, end-to-end encrypted Google Drive synchronization with Android.
- Connect a second device with a recovery key, synchronize manually or automatically, and keep both copies of conflicting edits.
- Russian and English interfaces with a system-language option and live switching.

## 1.2.0 - 2026-12-01

- Open HTTP and HTTPS links in notes in the default browser.
- Select notes with the context menu, Cmd-click, or Shift-click.
- Delete selected notes in one transaction and undo the whole batch, including pending reminders.
- Move the app into the Flow Notes monorepo and share JSON compatibility fixtures with Android.

The app identifier and SQLite schema are unchanged.

## 1.1.0 - 2026-10-03

- Refreshed the desktop interface with a charcoal sidebar, a light note stream,
  restrained green accents, and consistent monochrome action icons.
- Added a draggable header and a dismiss button to Quick Capture. Its position
  is retained while the app is running, and dismissing it keeps the current draft.
- Added word counts and explicit save buttons to the main composer and Quick Capture.
- Moved JSON import and export into Settings. Imported notes refresh the main
  stream without restarting the app.
- Updated the Settings interface and accessibility labels.
- Restored note actions appearing on hover or keyboard focus. Touch controls
  remain visible, and selected favorites use a solid star with a clear action label.
- Added frontend interaction tests using a mock Tauri bridge.
- Added a regression test for preserving notes, favorites, reminders, and
  settings when an existing database is reopened.

The app identifier, SQLite schema, and reminder API are unchanged. Notes and
settings remain in the existing local application-data location.

## 1.0.0 - 2026-09-03

- First public release for macOS on Apple Silicon.
- Local note stream, search, favorites, inline editing, and reminders.
- Quick Capture with a configurable global shortcut.
- Tray menu, background mode, and launch at login.
- JSON import and export, automatic local backups, and local SQLite storage.

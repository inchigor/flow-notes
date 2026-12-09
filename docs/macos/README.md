# Flow Notes

A local-first notes utility for macOS, built with Tauri.

Flow Notes keeps notes on the device by default and supports optional
[encrypted Google Drive synchronization](../sync.md) with Android.

[User guide](../guide.md#english) · [Руководство](../guide.md#русский)

## Download

Download the latest macOS installer from [GitHub Releases](https://github.com/inchigor/flow-notes/releases/tag/macos-v2.2.2).
The current release is built for Apple Silicon (arm64).

Quit Flow Notes, open the DMG, and drag Flow Notes into Applications. To update,
replace the existing app. The app identifier and local data location are
unchanged in version 2.2.2; replacing the app does not require deleting notes
or settings.

The app has an ad-hoc signature. This release has no Apple Developer ID signature or notarization. macOS may show
a security warning when opening it for the first time.

See [CHANGELOG.md](CHANGELOG.md) for release notes.

## Features

- Fast note capture and chronological note stream
- Light, dark, and system themes
- Hashtags with clickable filters and autocomplete
- Checklists inside notes: `- [ ]` items you can tick without opening the editor
- Quick filters for favorites, photos, reminders, and tags, plus date jump
- Search, favorites, inline editing, and deletion
- Photo notes with optional captions: paste, drop, or pick an image, including in Quick Capture
- Draggable Quick Capture window with a configurable global shortcut
- Reminders with native notifications
- Tray menu, background mode, and launch-at-login setting
- JSON import and export from Settings, plus ZIP backups with original images
- About section with the installed version, offline guide, project links, and a manual update check
- Automatic local backups
- Settings for launch behavior, Quick Capture, note text size, and backups
- Local SQLite storage

## Screenshots

### Notes

![Flow Notes main window](screenshots/main.jpg)

### Note actions and favorites

![Note actions on hover with a selected favorite](screenshots/note-actions.jpg)

### Quick Capture

![Flow Notes Quick Capture](screenshots/quick-capture.jpg)

## Privacy

Notes, settings, and automatic backups are stored locally in the app's macOS
application-data location. With sync off, the app keeps notes local. With
sync on, only encrypted note revisions are sent to the connected Google
Drive vault. Flow Notes includes no analytics, telemetry, or updater.

## Requirements

- macOS
- Node.js and npm for development
- Rust toolchain
- Tauri development prerequisites for macOS

The configured release target is macOS. No Windows or Linux release support is
claimed here.

## Development

Run the following commands from the repository’s `macos/` directory.

Install dependencies and start the Tauri development workflow:

```sh
npm install
npm run tauri:dev
```

The project uses Tauri's static frontend workflow with the files in `public/`.

## Build

```sh
npm run tauri:build
```

The macOS app bundle is created under
`src-tauri/target/release/bundle/macos/`, and the DMG under
`src-tauri/target/release/bundle/dmg/`.

For distribution with Google Drive sync, use the
[release build with bundled Desktop OAuth](../sync.md#release-prerequisites).

## Data and backups

Flow Notes stores its SQLite database in its macOS application-data location.
Automatic backups are written locally alongside app data. Notes can also be
exported to and imported from JSON files through the app.

## Tests

Run the frontend interaction checks with Node.js 18 or later and the Rust
backend tests:

```sh
node --test tests/frontend.test.cjs
cargo test --manifest-path src-tauri/Cargo.toml --locked
```

The frontend checks use a mock Tauri bridge and do not access app data.

## License

[MIT](../../LICENSE)

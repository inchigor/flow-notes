<div align="center">
  <img src="macos/public/flow-notes.png" alt="Flow Notes logo" width="80">

  <h1>Flow Notes</h1>

  <p><strong>Your thoughts, in a chat with yourself.</strong></p>

  <p>A private space for ideas, reminders, and passing thoughts. Write like you're sending yourself a message, then find it again in a single chronological timeline.</p>

  <p>
    <img src="https://img.shields.io/badge/macOS-475569?style=flat-square" alt="macOS">
    <img src="https://img.shields.io/badge/Android-475569?style=flat-square" alt="Android">
    <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-475569?style=flat-square" alt="MIT license"></a>
    <img src="https://img.shields.io/badge/Local--first-236955?style=flat-square" alt="Local-first">
  </p>

  <p>
    <strong><a href="https://github.com/inchigor/flow-notes/releases/download/macos-v2.2.3/Flow-Notes-macOS-2.2.3-arm64.dmg">Download for macOS</a></strong>
    &nbsp;·&nbsp;
    <strong><a href="https://github.com/inchigor/flow-notes/releases/download/android-v2.2.3/Flow-Notes-Android-2.2.3.apk">Download for Android</a></strong>
  </p>

  <p><sub>Apple Silicon DMG · Android 8.0+ APK · <a href="https://github.com/inchigor/flow-notes/releases">Release notes and checksums</a></sub></p>

  <p>
    <a href="https://alternativeto.net/software/flow-notes/about/?utm_source=badge&amp;utm_medium=referral">
      <img src="https://alternativeto.net/static/badges/badge-compact-color.svg" alt="Flow Notes | AlternativeTo" width="244" height="79">
    </a>
  </p>
</div>

<table>
  <tr>
    <th>macOS</th>
    <th>Android</th>
  </tr>
  <tr>
    <td valign="top"><img src="docs/macos/screenshots/main.jpg" alt="Flow Notes on macOS with a chronological note timeline and a composer" width="620"></td>
    <td valign="top">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="docs/android/screenshots/timeline-dark-en.png">
        <img src="docs/android/screenshots/timeline-light-en.png" alt="Flow Notes on Android showing notes as chat messages" width="188">
      </picture>
    </td>
  </tr>
</table>

## User guide

[English](docs/guide.md#english) · [Русский](docs/guide.md#русский)

The user guide is also available offline in **Settings → About**. The About section shows the installed version and checks for platform updates when you select **Check for updates**.

## Capture and find

- **Quick Capture** puts a new note one shortcut away. On Android, a home-screen widget and a Quick Settings tile open capture without the timeline.
- **Photo notes** can stand alone or include a comment. On Android, take a photo, choose from the gallery, or share an image to Flow Notes. On macOS, paste, drop, or pick an image. Quick Capture accepts photos on both platforms.
- **Light, dark, and system themes** are available on macOS; Android already supports all three.
- **Search and favorites** bring important notes back into view.
- **Tags and filters** organize notes without folders. Write `#tag` in a note, then filter the timeline by tag, photo, or reminder; search combines with the active filter.
- **Checklists** live inside a note as `- [ ]` lines. Press Enter to add the next item, and click or tap a checkbox to mark it done.
- **Jump to a date** moves the timeline to a chosen day.
- **Reminders** let you return to a thought at the right time.
- **Clickable links** open HTTP and HTTPS URLs in your browser.
- **Multi-select and undo** let you clear several notes together and restore them if needed.
- **JSON and ZIP backups** let you move text notes or a library with original images between macOS and Android.

## Your notes stay on your device

Each app works offline and stores note records in a local SQLite database, with photo originals kept in separate local files. Flow Notes includes no telemetry. You can move notes between devices with a [portable JSON file](shared/README.md).

Flow Notes 2.0.0 adds [optional encrypted Google Drive sync](docs/sync.md) across macOS and Android. Synchronization starts only when you connect a vault. Note revisions and photo originals are encrypted on your device before upload. A recovery key connects your other device.

[App homepage](https://inchigor.com/flow-notes/) · [Privacy policy](https://inchigor.com/flow-notes/privacy/) · [Terms of use](https://inchigor.com/flow-notes/terms/)

<details>
<summary>Build from source</summary>

### macOS

Requires Node.js, npm, Rust, and Xcode Command Line Tools.

```sh
cd macos
npm ci
node --test tests/frontend.test.cjs
cargo test --release --manifest-path src-tauri/Cargo.toml --locked
CI=true npm run tauri:build
```

[macOS setup, more screenshots, and changelog](docs/macos/README.md)
· [Packaging the macOS release with Google Drive sync](docs/sync.md#release-prerequisites)

### Android

Requires JDK 25 and Android SDK Platform 37.

```sh
cd android
./gradlew :app:assembleDebug :app:lintDebug :app:assembleDebugAndroidTest
```

[Android setup, more screenshots, and changelog](docs/android/README.md)

</details>

[MIT license](LICENSE)

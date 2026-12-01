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
    <strong><a href="https://github.com/inchigor/flow-notes/releases/download/macos-v1.2.0/Flow-Notes-macOS-1.2.0-arm64.dmg">Download for macOS</a></strong>
    &nbsp;·&nbsp;
    <strong><a href="https://github.com/inchigor/flow-notes/releases/download/android-v1.0.0/Flow-Notes-Android-1.0.0.apk">Download for Android</a></strong>
  </p>

  <p><sub>Apple Silicon DMG · Android 8.0+ APK · <a href="https://github.com/inchigor/flow-notes/releases">Release notes and checksums</a></sub></p>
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

## Capture and find

- **Quick Capture** puts a new note one shortcut away.
- **Search and favorites** bring important notes back into view.
- **Reminders** let you return to a thought at the right time.
- **Clickable links** open HTTP and HTTPS URLs in your browser.
- **Multi-select and undo** let you clear several notes together and restore them if needed.
- **JSON import and export** let you back up your notes or move them between macOS and Android.

## Your notes stay on your device

Each app stores notes in a local SQLite database. Flow Notes has no account system, telemetry, or automatic cloud sync. To move notes between devices, export a [portable JSON file](shared/README.md) and choose where to save or send it.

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

### Android

Requires JDK 25 and Android SDK Platform 37.

```sh
cd android
./gradlew :app:assembleDebug :app:lintDebug :app:assembleDebugAndroidTest
```

[Android setup, more screenshots, and changelog](docs/android/README.md)

</details>

[MIT license](LICENSE)

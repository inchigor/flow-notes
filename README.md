# Flow Notes

Flow Notes is a local-first app for sending quick notes and reminders to yourself. The macOS and Android apps keep their own local SQLite data and exchange notes through [portable JSON files](shared/README.md).

| Platform | Source | Documentation |
| --- | --- | --- |
| macOS | [Tauri desktop app](macos/) | [Setup, screenshots and data](docs/macos/README.md) · [Changelog](docs/macos/CHANGELOG.md) · [macOS 1.2.0](https://github.com/inchigor/flow-notes/releases/tag/macos-v1.2.0) |
| Android | [Kotlin, Compose and Room app](android/) | [Setup, screenshots and data](docs/android/README.md) · [Changelog](docs/android/CHANGELOG.md) · [Android 1.0.0](https://github.com/inchigor/flow-notes/releases/tag/android-v1.0.0) |

Both apps support a chronological note stream, search, favorites, reminders, quick capture and manual JSON import/export. Notes stay local. The apps have no account system, background sync or telemetry.

Each platform has its own version, tag, and installer in [GitHub Releases](https://github.com/inchigor/flow-notes/releases).

## Build and test

Run each block from the repository root.

**macOS** requires Xcode Command Line Tools, Node.js, npm and Rust.

```sh
cd macos
npm ci
node --test tests/frontend.test.cjs
cargo test --release --manifest-path src-tauri/Cargo.toml --locked
CI=true npm run tauri:build
```

Find the app and DMG under `macos/src-tauri/target/release/bundle/` when using the default target directory.

**Android** requires JDK 25 and Android SDK Platform 37. Set `JAVA_HOME` and `ANDROID_HOME`, or open `android/` in Android Studio.

```sh
cd android
./gradlew :app:assembleDebug :app:lintDebug :app:assembleDebugAndroidTest
```

Find the debug APK under `android/app/build/outputs/apk/debug/`. For on-device tests, use a dedicated emulator with notifications and exact alarms enabled for Flow Notes, then run `./gradlew :app:connectedDebugAndroidTest` from `android/`. Signing keys and local configuration belong outside version control.

## Shared files

[shared/](shared/) documents the existing exchange format and contains synthetic fixtures exercised by both platforms. [docs/](docs/) contains platform guides and screenshots.

[MIT license](LICENSE)

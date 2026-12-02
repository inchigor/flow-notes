# Encrypted Google Drive synchronization

Sync is off by default. Each device uses its local SQLite database. After linking,
changes made offline or while paused are retained in the local journal. A resumed
connection exchanges the pending operations. Google Drive receives AES-256-GCM
envelopes in the hidden `appDataFolder`, using only `drive.appdata`.

## Connect two devices

1. Open Settings → Synchronization on either device and create a vault. Select
   the dedicated test Google account. Save the recovery key privately.
2. On the other device, select the same Google account and connect with that key.
   The authenticated vault marker prevents pairing to the wrong account or key.
   Existing local notes are included in the initial merge.
3. Use **Sync now** for a manual pass. macOS checks automatically while Flow Notes
   is running. Android uses network-constrained WorkManager scheduling, subject to
   the system's background timing.
4. Use **Pause sync** to stop network activity. Reconnect if the Google grant expires.
   The recovery key is held by macOS Keychain or wrapped by Android Keystore.
   Two offline devices can each deliver a scheduled reminder.

## Release prerequisites

Public sync requires an external production OAuth project with Desktop and
release-signed Android clients. The current macOS build loads its Desktop
client from a private local JSON. A clean installation needs a release OAuth
configuration to connect. Validate sign-in and a two-device exchange with a
Google account outside the test-user list before publishing. If the OAuth
project changes, rehearse moving existing test vaults while preserving local
notes and keeping the original vault available until migration is verified.

## Isolated test builds

- **macOS** — From `macos/`, run
  `npm run tauri:build -- --config src-tauri/tauri.sync-dev.conf.json --bundles app --debug`.
  Launch the resulting **Flow Notes Sync Dev.app** from the build directory.
  Its bundle ID is `com.flownotes.desktop.syncdev`, with its own local database
  and Keychain service. Keep the Desktop OAuth JSON outside Git with permissions
  `600`. The app uses `~/.config/flow-notes-sync/desktop.json` or the absolute
  path in `FLOW_NOTES_SYNC_DESKTOP_JSON`.
- **Android** — Build `android/gradlew -p android :app:assembleDebug :app:assembleDebugAndroidTest`.
  The debug APK has package `com.flownotes.android.syncdev` and its own database.
  Register that package and the actual APK certificate SHA-1 in the same Google
  Cloud test project. The existing external test keystore can be selected with
  `FLOW_NOTES_PROBE_ANDROID_KEY`. The app takes no Android OAuth credential JSON.

Use only synthetic notes in these builds. Both platforms test the same
[wire-format fixture](../shared/fixtures/sync-v1.json) and
[causal history fixture](../shared/fixtures/sync-history-v1.json).
The [protocol](../shared/sync/PROTOCOL.md) describes conflict copies and tombstones.
The journal and the Drive history are append-only in this development version.
Large history compaction and rotation of an existing vault key are outside v1.

# Encrypted Google Drive synchronization

Sync is off by default. Each device uses its local SQLite database. After linking,
changes made offline or while paused are retained in the local journal. A resumed
connection exchanges the pending operations. Google Drive receives AES-256-GCM
envelopes in the hidden `appDataFolder`, using only `drive.appdata`.

## Connect two devices

1. Open Settings → Synchronization on either device and create a vault. Select
   the Google account you want to use on both devices. Save the recovery key privately.
2. On the other device, select the same Google account and connect with that key.
   The authenticated vault marker prevents pairing to the wrong account or key.
   Existing local notes are included in the initial merge.
3. Use **Sync now** for a manual pass. macOS checks automatically while Flow Notes
   is running. Android uses network-constrained WorkManager scheduling, subject to
   the system's background timing.
4. Use **Pause sync** to stop network activity. Reconnect if the Google grant expires.
   The recovery key is held by macOS Keychain or wrapped by Android Keystore.
   Two offline devices can each deliver a scheduled reminder.

## Automatic synchronization

An enabled vault syncs four seconds after a committed local change. Consecutive
changes share a single pass. Opening or returning to the app checks for updates
if the last successful pass was more than 60 seconds ago. If a change arrives
during a pass and remains queued, another pass follows. Manual and automatic
passes share the same lock.

macOS keeps a 90-second background interval. Android keeps a 15-minute
WorkManager interval with a network requirement. Automatic retries after network
errors back off from 15 seconds to five minutes. Local notes and queued changes
remain available offline.

## Image notes and 2.0.0

Image-capable clients use the same account and recovery key as 2.0.0.
Text notes continue to synchronize with 2.0.0 clients. Photos and their
comments appear on image-capable clients. Each original is encrypted before
upload and verified before the receiving client displays the note. See the
[image protocol](../shared/sync/PROTOCOL.md#image-notes) for the upload order,
retries, and how local files and Drive history are retained.

## Retention in Google Drive

Deleting an image note creates an encrypted deletion record. Google Drive
retains the original and the earlier revisions, including after local cleanup.
This lets offline devices replay their history, apply concurrent edits, and
restore deleted notes through Undo. Originals can also be shared by multiple
notes or conflict copies. The current protocol has no automatic Drive cleanup
or history compaction.

## Release prerequisites

Public sync requires an external production OAuth project with Desktop and
release-signed Android clients and only the `drive.appdata` scope. Link the
[privacy policy](privacy.md) and [terms of use](terms.md) from the app homepage
on the authorized domain. Complete the Google Auth Platform Branding and
Audience setup. Validate sign-in and a two-device exchange with a Google
account outside the test-user list before publishing.

Build the public macOS installer from `macos/` with the Desktop app client used
by the existing linked vaults. Using the same client ID preserves the
compatibility of their existing Google refresh tokens. Keep the downloaded
Desktop app JSON outside Git with permissions `600`.

```sh
FLOW_NOTES_RELEASE_DESKTOP_JSON=/absolute/private/path/desktop.json npm run tauri:release
```

The build embeds only the public Desktop client's `client_id` and the
`client_secret` parameter Google requires for this client. The app uses PKCE and
the system browser. Users can connect without a configuration file. User tokens
and recovery keys remain in platform storage. Keep development clients in a
separate OAuth project. If the production project changes, verify an explicit
vault migration before replacing either release client.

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
The journal and the Drive history are append-only in version 2.0.0.
Large history compaction and rotation of an existing vault key are outside v1.

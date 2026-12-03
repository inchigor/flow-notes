# Flow Notes privacy policy

## Local use

Flow Notes stores notes, photos, reminders, and settings on your device. It works offline and includes no analytics, telemetry, or advertising. Exported JSON and ZIP backups are readable files. A photo backup includes the original bytes and any metadata already present in the image. Store or share exports only where you want them to be available.

## Optional Google Drive synchronization

When you turn on synchronization, Flow Notes uses the Google account you select and requests the `drive.appdata` permission. This lets Flow Notes read and write its own hidden application data in your Google Drive. Flow Notes uses this access to synchronize the vault between your devices. It encrypts note changes and photo originals on your device before uploading them. Google Drive receives encrypted files with opaque names and the file metadata needed to store and retrieve them. Flow Notes has no server that receives or decrypts note contents.

The recovery key remains on your devices unless you choose to copy or transfer it. On macOS, the recovery key and the Google refresh token are stored in macOS Keychain. On Android, the recovery key is protected by Android Keystore and Google Play services manages Google authorization. Flow Notes does not sell Google user data or use it for advertising. Its use of information received from Google APIs follows the [Google API Services User Data Policy](https://developers.google.com/terms/api-services-user-data-policy), including the Limited Use requirements.

## Retention and deletion

You can pause synchronization in Flow Notes. Pausing keeps the existing vault files in Google Drive. The vault retains encrypted revision history, including deletion records, to synchronize changes between devices. The vault retains earlier encrypted revisions and originals after a note is deleted. Flow Notes eventually removes local image files when they are no longer needed by notes, Undo, or pending sync operations. To remove the entire cloud copy, use Google Drive’s app management settings to delete Flow Notes’ hidden app data. You can also revoke access in your [Google Account settings](https://myaccount.google.com/connections). These Google settings do not delete the local notes or exports you keep on your devices.

For privacy questions, use the support contact listed on the Google consent screen. The project’s [issue tracker](https://github.com/inchigor/flow-notes/issues) is public.

# Flow Notes Drive API v3 prototype

The Rust CLI and the Android probe exchange two synthetic JSON files via
`appDataFolder`. Both request only
`https://www.googleapis.com/auth/drive.appdata`. The prototype has no integration
with the stable apps or their databases.

## One Google Cloud project, two OAuth clients

1. Create a dedicated test project in the [Google Cloud Console](https://console.cloud.google.com/projectcreate).
   Keep the default [Standard Tier](https://developers.google.com/workspace/drive/api/guides/quotas)
   and leave the project without a Cloud Billing account.
2. Select the new project and [enable Google Drive API](https://console.cloud.google.com/apis/library/drive.googleapis.com).
3. In [Google Auth Platform](https://console.cloud.google.com/auth/overview), complete
   Branding, then select **External** and keep **Testing** in Audience. Add a dedicated
   Google account under **Test users**. Under **Data Access**, add only
   `https://www.googleapis.com/auth/drive.appdata`.
4. In [Clients](https://console.cloud.google.com/auth/clients), create a **Desktop app**
   client. Keep its JSON outside the repository in a file with mode `600`.
5. Sign the Android probe with a dedicated debug keystore outside the repository.
   Create an **Android** OAuth client in the same project with package name
   `com.flownotes.syncprobe` and the SHA-1 fingerprint of that signing certificate.
   The Android probe uses Google Play services to resolve its registered client
   from the package and certificate.

The [Google Cloud client setup guide](https://developers.google.com/workspace/guides/create-credentials)
describes both client types. Keep the desktop client JSON and the Android key in
a private directory. The macOS CLI and the worker keep bearer tokens in memory;
Google Play services manages its own Android token cache.

## Build and run

From the repository root, using the existing Android wrapper and an installed
Android SDK 37:

```sh
export FLOW_NOTES_PROBE_ANDROID_KEY=/absolute/path/to/probe.keystore
android/gradlew -p prototypes/drive-sync/android assembleDebug assembleDebugAndroidTest

export FLOW_NOTES_PROBE_DESKTOP_JSON=/absolute/path/to/desktop.json
cargo test --locked --manifest-path prototypes/drive-sync/macos/Cargo.toml
cargo run --locked --manifest-path prototypes/drive-sync/macos/Cargo.toml
```

Generate a dedicated keystore if one has not been provisioned and register its
actual certificate fingerprint in Cloud Console. Reuse that key for subsequent
builds of the same prototype client.

```sh
keytool -genkeypair -keystore "$FLOW_NOTES_PROBE_ANDROID_KEY" -storetype PKCS12 \
  -storepass android -keypass android -alias androiddebugkey -keyalg RSA \
  -keysize 2048 -validity 3650 -dname 'CN=Flow Notes Drive Probe'
keytool -list -v -keystore "$FLOW_NOTES_PROBE_ANDROID_KEY" -storepass android \
  -alias androiddebugkey
```

1. On macOS, grant access to the test account in the browser. The CLI uses PKCE
   and an ephemeral loopback port. It uploads and reads back the macOS marker,
   and confirms that the printed run UUID is ready to use on Android.
2. Install the debug APK on a Google Play-enabled test emulator. Add the same
   test account to the emulator, grant Drive access in the probe, enter the UUID,
   and select **Queue background round trip**. The app goes to the background.
3. Allow WorkManager to run after its 15-second minimum delay. The worker obtains
   an access token silently, clears that token from the local cache, requests
   authorization again, and checks for a distinct token without displaying a
   consent window. It uses that token to verify the macOS marker and write and
   read back the Android reply. The UI reports transfer and token renewal
   separately. If Google repeats the bearer after cache eviction, transfer can
   still pass while renewal remains unverified. The test does not wait for
   natural token expiry.
4. Press Enter in the CLI until it reports the Android reply verified. Confirm
   cleanup to delete the two synthetic files. An interrupted run can be cleaned
   up with `cargo run --locked --manifest-path prototypes/drive-sync/macos/Cargo.toml -- cleanup RUN_UUID`.

Run the Android fixture tests on the test emulator with
`adb -s SERIAL shell am instrument -w com.flownotes.syncprobe.test/androidx.test.runner.AndroidJUnitRunner`
after installing both debug APKs.

## Public OAuth distribution

Google classifies `drive.appdata` as [non-sensitive](https://developers.google.com/workspace/drive/api/guides/appdata).
A public release uses a separate production Cloud project, a public homepage
with a privacy policy, and brand verification to show the app name or logo.
Register production Android package and signing-certificate fingerprints for
each distribution signature. External Testing grants with this scope expire
after seven days. [OAuth policy](https://developers.google.com/identity/protocols/oauth2/policies)
· [Branding](https://support.google.com/cloud/answer/15549049)
· [Audience](https://support.google.com/cloud/answer/15549945)

## Background authorization after reboot and token expiry

On the isolated Android emulator with the test account already authorized, run
the opt-in WorkManager probe. It does one scoped Drive request per stage and
writes no Drive objects.

```sh
adb -s SERIAL shell am instrument -w \
  -e class com.flownotes.syncprobe.ExpiryProbeTest \
  -e liveExpiryProbe true \
  com.flownotes.syncprobe.test/androidx.test.runner.AndroidJUnitRunner
```

Open the probe once and send it to the background to resume work after
instrumentation. Wait for the baseline worker to finish, then reboot this
emulator. A check scheduled after two minutes verifies the boot count changed
and the token still has Drive access. The expiry check is scheduled after
70 minutes. It compares a private SHA-256 digest and checks Drive access
without clearing the token cache. WorkManager reports each outcome. The
digest is removed after the expiry check.

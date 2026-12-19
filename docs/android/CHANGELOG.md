# Android changelog

## 2.2.4 - 2026-12-19

- Settings is now a short category list (Appearance, Reminders, Sync, Data, About) with current-state summaries; each category opens its own page. All actions are unchanged, and rows have proper accessibility labels and states.
- The home-screen widget can be configured per instance: System, Light, Dark, or Transparent. Text no longer clips in narrow placements.
- New app icon: a mint "Cascade" mark of three folded message strokes.
- ZIP import stops copying at a 512 MiB cap, and JSON export keeps an overdue, unfinished reminder.
- Checklist markers inside fenced code blocks are treated as plain text.

The APK is signed with the existing release key and versionCode 12 installs over 2.2.3 without clearing notes, settings, or the sync vault.

## 2.2.3 - 2026-12-19

- Capture without opening the timeline: a home-screen widget and a Quick Settings tile open quick capture directly. Saving returns to your previous screen, and drafts stay local and work offline.
- About now includes Star on GitHub and Support development links.

The APK is signed with the existing release key and versionCode 11 installs over 2.2.2 without clearing notes, settings, or the sync vault.

## 2.2.2 - 2026-12-09

- Checklists inside notes: `- [ ]` lines render as tickable checkboxes in the timeline, composer, capture screen, and editor. The Enter key adds the next item, and Enter on an empty item ends the list. The note keeps its plain-text format, so JSON/ZIP backups and sync stay compatible with older versions.

The APK is signed with the existing release key and versionCode 10 installs over 2.2.1 without clearing notes, settings, or the sync vault.

## 2.2.1 - 2026-12-08

- Added Copy to the note menu.
- Rename a tag from the tag chips to update it in every note at once.

The APK is signed with the existing release key and versionCode 9 installs over 2.2.0 without clearing notes, settings, or the sync vault.

## 2.2.0 - 2026-12-05

- Added hashtags in note text, clickable tag filters, and tag autocomplete in the composer, capture screen, and editor.
- Added quick filters for photos, reminders, and tags, plus a jump-to-date picker. Filters and search can be combined.
- Hashtags that follow links keep the same accent highlight as other tags.

## 2.1.1 - 2026-12-03

- About in Settings shows the installed version, an offline English and Russian guide, project and privacy links, and a manual version check for this platform.
- Enabled sync starts about four seconds after a local change, combines consecutive changes, and checks when the app returns after 60 seconds without a successful sync. Network retries back off.

## 2.1.0

- Photo notes support optional captions, previews, favorites, reminders, deletion, and Undo. Take a photo, pick an image, or share it to Flow Notes. Quick Capture accepts photos.
- Encrypted Google Drive sync exchanges photos between image-capable clients. Text notes continue to sync with 2.0.0.
- Export and restore ZIP backups with original images.

## 2.0.0 - 2026-12-02

- Optional, end-to-end encrypted Google Drive synchronization with macOS.
- Connect a second device with a recovery key, synchronize manually or in the background, and keep both copies of conflicting edits.
- The release build uses the existing Android signing key and version code 5.

## 1.0.0 - 2026-12-01

- First public Android release with a chronological note stream, search, favorites, and reminders.
- Capture notes from a launcher shortcut or Android sharing, and share notes from the timeline.
- Open HTTP and HTTPS links in the browser and select, delete, or restore groups of notes.
- Import and export portable JSON compatible with macOS.
- English and Russian interfaces, with light, dark, and system themes.

This release uses the Flow Notes Android release signing key. Android will not install it over a debug build signed with a different key. Export your notes before moving from a debug installation to the release APK.

# Contributing

Thanks for helping make Archivio a free file manager.

## Ground Rules

- Keep the project GPL-3.0-or-later compatible.
- Do not copy proprietary UI assets, icons, branding, strings, or trade dress from Solid Explorer or any other app.
- Do not add ads, analytics, trackers, telemetry, Google Play Services, or proprietary cloud SDKs.
- Prefer F-Droid-compatible dependencies with clear licenses.
- Keep WebView UI assets local and dependency-free unless there is a strong reason.
- Treat filesystem operations as high-risk code: validate paths, preserve user data, and add tests.

## Development

Build the debug APK:

```sh
gradle :app:assembleDebug
```

Recommended checks before opening a pull request:

```sh
node --check app/src/main/assets/app.js
gradle :app:assembleDebug
```

## Pull Requests

Please include:

- A short summary of user-visible behavior.
- Any permission, privacy, or dependency changes.
- Test coverage or a manual test note.
- Screenshots for UI changes.

## Good First Areas

- Unit tests for `AccountBridge` and pure helper logic extracted from `FileBridge`.
- Storage Access Framework backend.
- Better keyboard navigation and accessibility.
- FLOSS network adapters for SMB/SFTP/WebDAV.
- Archive format support beyond ZIP using GPL-compatible libraries.

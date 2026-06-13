# Archivio

Archivio is a free, open-source Android file manager built with native Kotlin, a local WebView UI, and plain HTML/CSS/JavaScript assets. It is designed for power users who want clean local file operations without ads, analytics, trackers, Google Play Services, or proprietary cloud SDKs.

Archivio uses an original interface, icon, name, and artwork. It is not affiliated with any proprietary file manager.

## Current Features

- Kotlin `MainActivity` hosting a locked-down local WebView.
- Kotlin `FileBridge` for filesystem operations.
- HTML, CSS, and vanilla JavaScript in `app/src/main/assets/`.
- Single file panel with a left side panel for recent files, bookmarks, storage, access, and developer diagnostics.
- Roots, recent files, bookmarks, sorting, and search.
- Copy, move, rename, delete, create folder, and create text file.
- Built-in file preview with separate rendered preview and text-edit modes.
- Text editing for common text/code formats.
- ZIP creation and extraction using platform APIs.
- AES-GCM file encryption/decryption with PBKDF2-derived keys.
- SHA-256 file hashing.
- Android open/share intents through `FileProvider`.
- Local account sign-up/login with username, password, optional email/phone, and optional TOTP-style 2FA.
- Developer mode with bridge diagnostics, active pane state, selected paths, and storage permission state.
- No ads, analytics, trackers, Google Play Services, or `INTERNET` permission.

## Project Layout

```text
app/src/main/assets/index.html
app/src/main/assets/styles.css
app/src/main/assets/app.js
app/src/main/java/org/archivio/app/MainActivity.kt
app/src/main/java/org/archivio/app/FileBridge.kt
app/src/main/java/org/archivio/app/AccountBridge.kt
README.md
LICENSE
PRIVACY.md
CONTRIBUTING.md
CHANGELOG.md
.github/workflows/android.yml
FDROID_SUBMISSION.md
```

## Build On macOS

1. Install Android Studio and the Android SDK.
2. In Android Studio, open SDK Manager and install Android SDK Platform `36.1` and Build-Tools `36.1.0`.
3. Install JDK 17 and Gradle:

```sh
brew install openjdk@17 gradle
export JAVA_HOME="/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
```

On Intel Macs, replace `/opt/homebrew` with `/usr/local` if Homebrew is installed there.

4. Build the debug APK:

```sh
gradle :app:assembleDebug
```

The APK will be created at:

```text
app/build/outputs/apk/debug/app-debug.apk
```

You can also open this folder in Android Studio and run the `app` configuration.

## Install On A Samsung Android Phone

1. On the phone, enable Developer options: Settings > About phone > Software information, then tap Build number seven times.
2. Enable USB debugging: Settings > Developer options > USB debugging.
3. Connect the phone to the Mac with USB and approve the trust prompt.
4. Install with ADB:

```sh
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

5. Open Archivio. Grant the runtime media permission prompt.
6. For full file-manager behavior, use the in-app Access panel or Samsung settings: Settings > Apps > Special access > All files access > Archivio.

## F-Droid Submission Checklist

- Read `FDROID_SUBMISSION.md`.
- Replace placeholder URLs in `metadata/org.archivio.app.yml` with the real public repository, issue tracker, and release tag.
- Keep F-Droid metadata under `fastlane/metadata/android/` updated.
- Fork F-Droid's `fdroiddata` repository and open a New App merge request with `metadata/org.archivio.app.yml`.
- Tag a source release and provide a reproducible version name/version code.
- Add automated JVM/unit tests for bridge validation, account hashing/TOTP, ZIP slip prevention, and encryption round trips.
- Add instrumentation tests for WebView bridge behavior on Android.
- Decide whether to keep `MANAGE_EXTERNAL_STORAGE`; if so, document why it is essential for a file manager. A Storage Access Framework backend would reduce policy friction.
- Add optional FLOSS-only adapters for SMB/SFTP/WebDAV if network browsing is desired; do not add proprietary cloud SDKs or Google Play Services.
- Add FLOSS archive libraries if 7z/RAR/TAR formats are required.
- Add root-mode support only behind explicit user opt-in and shell capability checks.
- Keep release signing keys outside the repository.
- Run a dependency/license audit and confirm no anti-features are introduced.

## License

Archivio is licensed under GPL-3.0-or-later. See `LICENSE`.

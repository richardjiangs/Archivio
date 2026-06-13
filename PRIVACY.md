# Privacy Policy

Archivio is designed to work locally on your device.

## Data Collection

Archivio does not collect, sell, transmit, or upload personal data. The app has no ads, analytics, trackers, telemetry, crash-reporting SDKs, or Google Play Services dependency. The app does not request the Android `INTERNET` permission.

## Files

Archivio reads and writes files only when you browse locations or run file actions such as copy, move, rename, delete, preview, edit, ZIP, encrypt, decrypt, hash, open, or share.

Sharing and opening files uses Android system intents and only happens after a user action.

## Local Account

The account feature is local to the device. Username, optional email/phone, password salt/hash, sign-in state, and optional 2FA secret are stored in Android `SharedPreferences`.

Passwords are not stored directly. Archivio derives password hashes with PBKDF2-HMAC-SHA256. Optional 2FA uses a local TOTP-compatible secret.

The local account is not a cloud account and does not verify email or phone ownership.

## Permissions

Archivio may request media permissions and all-files access so it can act as a file manager. Android and the device manufacturer control what locations are available.

## Future Changes

Any future network, sync, cloud, or remote filesystem feature must be opt-in, documented, GPL-compatible, and implemented without trackers or proprietary SDK requirements.

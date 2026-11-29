# Security

- Permissions: CAMERA and VIBRATE for scanning; INTERNET and REQUEST_INSTALL_PACKAGES only for the optional in-app update check (GitHub releases, checksum-verified); WRITE_EXTERNAL_STORAGE only on Android 9 and older, to save a created QR to Pictures. No location, no contacts, no accounts.
- Scanning, QR creation and history never use the network.
- History is stored in private SharedPreferences, never uploaded or synced. It can be switched off or cleared from the app.
- Scanned links are opened only when you tap Open in the result sheet. Unencrypted (http) and unusual links show a warning first.
- Shared images and update files are served through a private, read-only content provider (no broad storage access).
- The only dependency is ZXing core 3.5.3 (pure Java QR decode/encode, Apache 2.0).

# LiteQR

Featherweight QR scanner + QR maker for Android. Fast, tiny, private.

- **Scan:** Camera2 preview, ZXing-core decode only, 150 ms throttle, vibrate on found code, pinch to zoom, scan from a gallery photo. Link / Wi-Fi / phone / email / contact / location / plain text, with Open / Connect / Add contact / Copy.
- **Create:** QR by type — text, link, Wi-Fi, phone, email, contact (vCard), location — with the right form for each → QR image, save to Pictures/LiteQR or share.
- **History:** last 200 scans, on-device only. Tap to reopen, long-press to delete.
- **Quick access:** Quick Settings tile (pull the shade down, tap LiteQR) + in-app quick menu with the ▲ button: copy last, clear history, app settings, check for updates, donate.
- **Self-update:** checks GitHub releases on launch (at most every 6 hours) and in the quick menu — downloads the new APK, verifies its checksum, and installs it, exactly like LiteDocs.
- **Light:** Kotlin, minSdk 21, R8, one small dependency only — `com.google.zxing:core:3.5.3` (pure Java, no native code, no ML Kit, no CameraX, no Play Services). Target: well under 1 MB APK.
- **Private:** no account, no sync, no analytics, no ads. Permissions: Camera + Vibrate + Wi-Fi state + Internet (update check only) + install packages (self-update) + storage write on Android 9 and older only (saving created QRs). History never leaves the device.

## Build

```bash
./gradlew assembleRelease lintRelease
```

Release signing uses `QR_KEYSTORE_*` env vars (see `.github/workflows/build-apk.yml`).
Tag `v1.1.0` must match `versionName` in `app/build.gradle.kts`.

## Add it to your phone

Build the release APK in CI, download `LiteQR.apk` from the release, install it. The Quick Settings tile appears after you add it: pull the shade down → edit tiles → LiteQR.

## License

LiteQR is proprietary software. Copyright (c) 2026 Evilenor. All rights reserved.
The source code is published for review only — see [LICENSE](LICENSE). You may use
the official app for free, but you may not copy, rebrand, redistribute, or claim
the work as your own.

# LiteQR

Featherweight QR scanner + QR maker for Android. Fast, tiny, private.

- **Scan:** Camera2 preview, ZXing-core decode only, 150 ms throttle, vibrate on found code. Link / Wi-Fi / phone / email / plain text, with Open / Copy / Share.
- **Create:** any text, link or phone number → QR image, save to Pictures/LiteQR or share.
- **History:** last 200 scans, on-device only. Tap to reopen, long-press to delete.
- **Quick access:** Quick Settings tile (pull the shade down, tap LiteQR) + in-app quick menu with the ▲ button: copy last, clear history, app settings.
- **Light:** Kotlin, minSdk 21, R8, one small dependency only — `com.google.zxing:core:3.5.3` (pure Java, no native code, no ML Kit, no CameraX, no Play Services). Target: well under 1 MB APK.
- **Private:** no account, no sync, no analytics, no ads. Permissions: Camera + Vibrate only. History never leaves the device.

## Build

```bash
./gradlew assembleRelease lintRelease
```

Release signing uses `QR_KEYSTORE_*` env vars (see `.github/workflows/build-apk.yml`).
Tag `v1.0.0` must match `versionName` in `app/build.gradle.kts`.

## Add it to your phone

Build the release APK in CI, download `LiteQR.apk` from the release, install it. The Quick Settings tile appears after you add it: pull the shade down → edit tiles → LiteQR.

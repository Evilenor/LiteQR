<div align="center">

# LiteQR

**A featherweight QR scanner and QR maker for Android.**
Fast. Tiny. Private.

[![Release](https://img.shields.io/github/v/release/Evilenor/LiteQR?style=flat-square&color=4F8EF7)](https://github.com/Evilenor/LiteQR/releases/latest)
[![Android 5.0+](https://img.shields.io/badge/Android-5.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](#requirements)
[![APK size](https://img.shields.io/badge/APK-~175%20KB-informational?style=flat-square)](#why-liteqr)
[![Build](https://img.shields.io/github/actions/workflow/status/Evilenor/LiteQR/build-apk.yml?style=flat-square&label=build)](https://github.com/Evilenor/LiteQR/actions)
[![License](https://img.shields.io/badge/license-proprietary-lightgrey?style=flat-square)](LICENSE)

[**Download the latest APK**](https://github.com/Evilenor/LiteQR/releases/latest) · [فارسی](README.fa.md) · [Changelog](CHANGELOG.md) · [Security](docs/SECURITY.md)

<img src="docs/screenshots/result.png" width="200" alt="Scan result sheet with a clear main action">&nbsp;
<img src="docs/screenshots/barcode.png" width="200" alt="Product barcode result">&nbsp;
<img src="docs/screenshots/create.png" width="200" alt="Create QR with live preview">&nbsp;
<img src="docs/screenshots/history.png" width="200" alt="On-device scan history">

</div>

---

## Features

**Scan**
- **Adaptive scanning, no fixed box.** The whole visible picture is analysed, so a code can be anywhere on screen and any size. The frame glides onto the code it finds (white while searching, blue when locked, green when read).
- **Auto zoom.** A small, far or hard-to-read code is zoomed in on automatically and the zoom eases back out when it leaves. Tap to focus, pinch to zoom. Auto zoom can be turned off in the menu.
- Opens straight into the scanner. Camera2 preview with correct (non-stretched) aspect ratio on every phone.
- Reads normal and inverted (light-on-dark) QR codes, pinch to zoom, flashlight button (shown only on phones that have a flash).
- Scan from a gallery photo, including very large images (small codes in big photos are read from a full-resolution centre crop).
- Reads QR codes **and common barcodes**: EAN-13, EAN-8, UPC-A, UPC-E, Code 128, Code 39, ITF, Codabar, Data Matrix and Aztec. Barcodes held sideways work too.
- Understands links, Wi-Fi, phone numbers, email, SMS, locations, contacts (vCard), product barcodes (with a web search action) and plain text.
- Tuned for modest phones: cheap pass on every frame, heavier passes spread over time, and it automatically backs off when the phone is slow.
- One clear main action for each type: **Open link**, **Connect**, **Call**, **Send email**, **Open in Maps**, **Add contact**. Copy and Share are always one tap away.
- Safety first: unencrypted (`http`) links offer an https alternative, and unusual links need a second tap on every button that would open them.
- Text shared to LiteQR from any other app opens its result, even while LiteQR is already running.

**Create**
- Text, Link, Wi-Fi, Phone, Email, SMS, Contact and Location, each with a proper form. A mistyped value gets a specific hint instead of a silent empty preview.
- Live preview while you type. Save to `Pictures/LiteQR` or share. Sharing never fills your gallery with duplicate images.

**History**
- Your last 200 scans, stored on the phone only. Delete one, undo, or clear everything. Turning history off asks first and deletes the saved scans too. Wi-Fi passwords are masked in the list. Can be turned off in the menu.

**Everywhere you need it**
- A heart button on the scanner screen opens the support page (also in the menu).
- Quick Settings tile (Android 7+): pull the shade down, tap LiteQR, scan. On a locked phone the system unlock screen comes first; the tile never bypasses the lock screen.
- Edge-to-edge design that respects the status bar, navigation bar and keyboard. Dark theme, English and Persian (RTL) interface.
- Built-in updater: checks GitHub Releases every time you open the app (a tiny request, at most every 10 minutes), downloads the new version in the background, and shows **Install** when it is ready. Verifies size, SHA-256 and package identity first (an update with no checksum to check is refused), retries on a flaky connection and keeps working when the GitHub API is rate-limited.

## Why LiteQR

| | |
|---|---|
| **Tiny** | About 175 KB release APK. One dependency: [ZXing core](https://github.com/zxing/zxing) 3.5.3 (pure Java, no native code). |
| **Private** | No account, no analytics, no ads, no sync. Scanning, creating and history never touch the network. |
| **Dependency-free** | No ML Kit, no CameraX, no Play Services, no Compose. R8-shrunk. |
| **Robust** | Safe camera state handling (no double-open, no leaks on pause), per-device resolution selection, unit-tested payload parsing. |

## Install

1. Open the [latest release](https://github.com/Evilenor/LiteQR/releases/latest) on your phone.
2. Download **`LiteQR.apk`** and open it. Android will ask you to allow installs from your browser or file manager once.
3. Optional: add the Quick Settings tile (pull the shade down, edit tiles, LiteQR).

**Verify the download (optional).** Every release also contains `LiteQR.apk.sha256`:

```bash
sha256sum -c LiteQR.apk.sha256
```

On Windows PowerShell: `(Get-FileHash LiteQR.apk -Algorithm SHA256).Hash` and compare with the file.

### Requirements

Android 5.0 (API 21) or newer. A phone with a camera.

## Permissions

| Permission | Why |
|---|---|
| `CAMERA` | Live scanning. Asked on first use only. |
| `VIBRATE` | Short vibration when a code is found. |
| `FLASHLIGHT` | Flashlight button. |
| `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE` | Add a scanned Wi-Fi network. |
| `INTERNET` | Update check against GitHub Releases only. Nothing else uses the network. |
| `REQUEST_INSTALL_PACKAGES` | Install an update you approved. |
| `WRITE_EXTERNAL_STORAGE` (Android 9 and older) | Save a created QR to Pictures. Not requested on Android 10+. |

No location, contacts, accounts or background tracking. Details in [docs/SECURITY.md](docs/SECURITY.md).

## Build from source

You need **JDK 17** and the **Android SDK** (platform 35, build-tools 35.0.0). Android Studio is optional.

```bash
git clone https://github.com/Evilenor/LiteQR.git
cd LiteQR

# Windows
gradlew.bat assembleDebug testDebugUnitTest lintRelease assembleRelease

# macOS / Linux
./gradlew assembleDebug testDebugUnitTest lintRelease assembleRelease
```

Point Gradle at your SDK with `local.properties` (`sdk.dir=...`) or `ANDROID_HOME`. Outputs:

- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release.apk` (signed with the debug key unless the release key below is provided)

### Release signing

Release builds read these environment variables (they are GitHub Actions secrets in CI):

`QR_KEYSTORE_PATH`, `QR_KEYSTORE_PASSWORD`, `QR_KEY_ALIAS`, `QR_KEY_PASSWORD`

### Cutting a release

1. Bump `versionCode` / `versionName` in `app/build.gradle.kts`, update [CHANGELOG.md](CHANGELOG.md) and add `release-notes/vX.Y.Z.md`.
2. Merge to `main`, then push the tag `vX.Y.Z` (or run **Actions, Create release tag**). The tag must match `versionName`.
3. The **Build & Release** workflow builds with lint, verifies the signature, package name, version and SHA-256, checks the signing certificate matches the previous release, and publishes `LiteQR.apk` plus `LiteQR.apk.sha256` with the release notes.

## Project layout

```
app/src/main/java/com/evilenor/qr/
  MainActivity.kt       scanner screen, menu, share-intent handling
  CameraController.kt   Camera2 session with a safe open/close state machine
  ResultSheet.kt        result bottom sheet and per-type actions
  CreateActivity.kt     QR maker (8 types, live preview, save/share)
  HistoryActivity.kt    scan history (HistoryStore.kt = on-device storage)
  QrPayloads.kt         parsing of Wi-Fi, vCard, geo, mailto, tel, URLs
  QrCodec.kt            ZXing encode/decode wrappers
  update/Updater.kt     GitHub Releases self-updater
  QrTileService.kt      Quick Settings tile
app/src/test/           unit tests for payload parsing
```

## Support

Bugs and ideas: [open an issue](https://github.com/Evilenor/LiteQR/issues). If LiteQR is useful to you, you can support its development from the app menu or at [the-evilenor.vercel.app/support](https://the-evilenor.vercel.app/support).

## License

LiteQR is proprietary software. Copyright (c) 2026 Evilenor. All rights reserved.
You may use the official app for free, but you may not copy, rebrand, redistribute or claim the work as your own. The source is published for transparency and review only, see [LICENSE](LICENSE). Third-party notices are in [NOTICE](NOTICE).

# LiteQR Changelog

## 1.4.1 - 2026-12-01
- Updater rewritten to see new releases right away: checks every time the app is opened (at most every 10 min, was 6 hours), retries after a failed check, downloads the update in the background so the bar says Install, retries a failed download once.
- More robust check: the newest tag is read from the public releases page (no GitHub API quota); the API and the .sha256 file are fallbacks.

## 1.4.0 - 2026-12-01
- Adaptive scanning: whole visible picture analysed (no fixed box), scan frame sized from the screen and gliding onto the code (blue locked, green read).
- Auto zoom on small or far QR codes (menu toggle), tap to focus, pinch zoom.
- Unreadable-but-located codes are tracked; only the on-screen part of the frame is analysed. 26 unit tests.

## 1.3.0 - 2026-11-29
- Barcode support: EAN-13/8, UPC-A/E, Code 128, Code 39, ITF, Codabar, Data Matrix and Aztec, from camera and gallery, including sideways barcodes. Product barcodes get a Search-the-web action.
- Lighter per-frame decoding with adaptive back-off for modest phones.
- Heart (support) button on the scanner screen.
- APK about 175 KB. 16 unit tests.

## 1.2.0 - 2026-11-29
- Crash fixes (camera threading, double camera open, camera leak on pause, dialog on closing activity, huge gallery photos) and a rewritten, safer camera layer with per-device resolution and correct preview aspect ratio.
- Minimal redesign: icon top bar, framed scanner, 3 main actions, result sheet with a clear main action, full-screen Create QR with live preview, History screen.
- Shared text opens its result (also while the app is running), Wi-Fi passwords with escaped characters parse correctly, http/unusual link warning, no duplicate images when sharing, edge-to-edge insets, launcher icon on API 21-25, unit tests, updated security notes.

## 1.1.0 — 2026-11-29
- Wi-Fi connect from a scanned code (Android 10+), scan QR from a gallery photo, create QR by type (link / Wi-Fi / phone / email / contact / location), add a scanned vCard contact, pinch to zoom.
- Self-update like LiteDocs (GitHub releases, checksum-verified) + Donate button.
- Review fixes: update bar moved into the bottom panel (no overlap with the flash button on small screens), faster QR generation, saving a created QR works on Android 9 and older too.
- Proprietary license: source published for review only — no copying, rebranding or redistribution. Copyright headers in all source files, © footer in the app.

## 1.0.0 — 2026-11-29
- First release: fast QR scan (Camera2 + ZXing-core), QR maker, on-device history (200), Quick Settings tile, in-app quick menu (▲), flashlight, EN + FA.

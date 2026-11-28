# Security

- Permissions: CAMERA and VIBRATE only. No INTERNET, no storage, no location.
- History is stored in private SharedPreferences, never uploaded or synced.
- Scanned links are opened only when you tap Open in the result dialog.
- QR generation is fully offline.
- The only dependency is ZXing core 3.5.3 (pure Java QR decode/encode, Apache 2.0).

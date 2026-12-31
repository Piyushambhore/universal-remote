# Universal Remote v0.7.8 · OLED Android UI & pairing polish

[Live simulation](https://universal-remote.pages.dev/) · [Setup guide](https://github.com/Piyushambhore/universal-remote/blob/v0.7.8/SETUP.md) · [Previous v0.7.1](https://github.com/Piyushambhore/universal-remote/releases/tag/v0.7.1) · [v0.7.0](https://github.com/Piyushambhore/universal-remote/releases/tag/v0.7.0) · [v0.5.0](https://github.com/Piyushambhore/universal-remote/releases/tag/v0.5.0) · [v0.1.0](https://github.com/Piyushambhore/universal-remote/releases/tag/v0.1.0)

Combines the verified `v0.7.7` desktop pairing/session safeguards and ordered cursor motion with a brand-new native **OLED charcoal + cobalt** Android Jetpack Compose interface (`versionCode=15`).

## Highlights

- **Brand-new Android UI:** Pure `#090A0D` OLED charcoal canvas with restrained `#2563EB`/`#3B82F6` cobalt accents (zero gradients), calm single **Scan QR code** pairing screen, always-visible **Disconnect** header pill, dominant rounded dot-grid trackpad + tactile scroll rail, cohesive **Media / Type / Speed** tab bar, responsive portrait & landscape layouts, `≥48dp` touch targets, screen-reader labels, and `FLAG_SECURE` preserved.
- **Same debug signing key:** `Universal-Remote-0.7.8-android-test.apk` uses the same debug signing certificate (`62c9d0e0...070abd80`) as `v0.7.0`/`v0.7.1` for seamless in-place updates.
- **Desktop pairing & safety (`v0.7.7`):** Improved visible pairing, session guards, ordered motion dispatch, and `89` protocol/address/session/identity/persistence/QR/rate checks plus `4` HTTPS/WSS scenarios.

## Verification & Limits

- Verify every download against `SHA256SUMS.txt`.
- Desktop builds have no trusted publisher signature or Apple notarization.
- `Universal-Remote-0.7.8-android-test.apk` is a CI debug-signed testing APK (no Play Store release, no private signing keys committed or published).
- Automated CI validates Windows MSI clean/upgrade/uninstall, macOS DMG/Swift adapter, Playwright Chromium/WebKit tests, Android `18/18` JVM/TLS/coalescing tests, and lint.
- Microsoft Store MSIX `0.7.1.0` (`9P23PZTNDNS8`) remains untouched in certification.

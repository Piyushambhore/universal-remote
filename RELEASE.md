# Universal Remote v0.7.0 · Desktop + native Android preview

[Live simulation](https://universal-remote.pages.dev/) · [Setup guide](https://github.com/Piyushambhore/universal-remote/blob/v0.7.0/SETUP.md) · [Previous v0.5.0](https://github.com/Piyushambhore/universal-remote/releases/tag/v0.5.0) · [Original v0.1.0](https://github.com/Piyushambhore/universal-remote/releases/tag/v0.1.0)

Adds a **native Kotlin / Jetpack Compose Android testing APK** (`Universal-Remote-0.7.0-android-test.apk`) for same-Wi-Fi pairing **without installing any CA certificate**. The host generates a protected per-host TLS identity (DPAPI + owner ACLs on Windows, `0700`/`0600` on macOS) and encodes the endpoint, SPKI SHA-256 pin, certificate DER SHA-256 pin, short-lived one-time ticket and expiry in a v2 QR code.

The Windows x64 MSI/ZIP, Apple silicon DMG/TAR.GZ, macOS Swift adapter and trusted-HTTPS browser/iPhone PWA path are all preserved.

Verify every download against `SHA256SUMS.txt` before use.

## Signing and verification limits

- The desktop builds have no trusted publisher signature or Apple notarization.
- The Android APK is a **debug-signed testing APK** built in CI with an ephemeral runner debug key (no private signing key is committed or published, no Play Store release or production signing claim). Respect OS warnings.
- Physical Android, iPhone, Windows and macOS device combinations remain unverified. Automated tests use synthetic inputs, loopback/in-process TLS fixtures, wrong-pin/MITM/expired/SAN-mismatch tests and disposable CI runners.

Keep both endpoints in sight. Approved input affects any focused app. There is no screen sharing, file transfer, clipboard, arbitrary command endpoint, power control, automatic startup, relay or public control service.

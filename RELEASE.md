# Universal Remote v0.7.1 · Latency & UI polish preview

[Live simulation](https://universal-remote.pages.dev/) · [Setup guide](https://github.com/Piyushambhore/universal-remote/blob/v0.7.1/SETUP.md) · [Previous v0.7.0](https://github.com/Piyushambhore/universal-remote/releases/tag/v0.7.0) · [v0.5.0](https://github.com/Piyushambhore/universal-remote/releases/tag/v0.5.0) · [v0.1.0](https://github.com/Piyushambhore/universal-remote/releases/tag/v0.1.0)

Fixes Windows per-host identity export (`X509KeyStorageFlags.Exportable`), eliminates pointer movement lag on Android, and polishes the Midnight Glass UI on both Android and desktop.

## Key fixes in v0.7.1

- **Windows per-host identity fix:** Re-imports newly generated self-signed RSA-2048 certificates with `X509KeyStorageFlags.Exportable` so DPAPI-protected storage works reliably on Windows. Adds isolated persistence, reload, rotation, corruption-recovery, and wrong-IP SAN regression tests.
- **Smart Wi-Fi default & clear errors:** Desktop window selects the active private Wi-Fi IPv4 address by default (not `127.0.0.1`), puts the QR inside a crisp white quiet zone, tucks manual fallback details inside an expander, and shows mode-specific error messages.
- **Responsive pointer tracking:** Replaces v0.7.0's dropping 28 ms throttle with a bounded `O(1)` `MoveCoalescer` (zero dropped touch deltas, 22 ms pacing safely under the host's 50 msg/s limit, ordering barriers flushing pending motion before click/scroll/text/media/launch/release) and `TCP_NODELAY` on the pinned TLS socket.
- **UI polish:** Larger trackpad (`276 dp`), live **Pointer speed** slider (`0.5×`–`3.0×`), dedicated **Left click** button, refined Midnight Glass layout on both Android and Windows with zero heavy animations.

## Verification & limits

- Verify every download against `SHA256SUMS.txt`.
- Desktop builds have no trusted publisher signature or Apple notarization.
- `Universal-Remote-0.7.1-android-test.apk` is a CI debug-signed testing APK (no Play Store release, no private signing keys committed or published).
- Automated CI validates Windows MSI clean/upgrade/uninstall, macOS DMG/Swift adapter, Playwright Chromium/WebKit tests, Android JVM/TLS/coalescing tests, and lint.
- Real-device Android → Windows pairing was reported working on the local v0.7.0 hotfix build; physical re-verification of v0.7.1 across all phone/desktop combinations remains open.

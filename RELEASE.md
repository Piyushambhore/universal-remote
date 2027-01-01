# Universal Remote v0.8.1 • Connection stability & live keyboard

Preview prerelease. Read `SETUP.md` before installing and verify every download against `SHA256SUMS.txt`.

## What changed in v0.8.1
- **Drag stability fix:** Android sends a 1-second `status` keepalive only while a drag button is held so pausing a drag no longer hits the host's 3-second dead-man release timer. The host still releases any stuck drag button cleanly if the phone disappears.
- **Safe drag auto-release:** Pressing media, click, scroll, Calculator, or typing actions during an active drag cleanly sends `drag("up")` first and suppresses duplicate stale UI `drag("up")` events.
- **Focus-loss handling:** Missing or changed desktop focus disarms live typing only instead of closing the entire session.
- **Screen-awake while connected:** Android sets `FLAG_KEEP_SCREEN_ON` only during `SessionState.Connected` (cleared on disconnect/`onStop`) so auto-lock does not terminate active control.
- **Sanitized close reasons:** The host sends a bounded 250 ms WebSocket Close frame with a constant reason (`drag-timeout`, `idle-timeout`, `owner-revoked`, `session-expired`, `rate-limit`, `invalid-frame`, `input-error`, `socket-closed`) and records a sanitized line in `%LOCALAPPDATA%\UniversalRemote\last-session.log` (zero IPs, QR codes, tickets, or typed text).
- **Network churn hardening:** `DesktopSafety` revokes on `NetworkAddressChanged` only when the selected bound IPv4 address is no longer active on an operational interface.
- **0.8 feature discoverability:** Added visible capability badges (`Live keys`, `Drag`, `Scroll`, `Media`, `Calc`) on Android and clear setup notes covering live keyboard (`Type` tab), hold-to-drag, two-finger scroll, and user-selected session duration (`15 min / 30 min / 1 hr / Until disconnect`).

## Truthful scope, signing & testing limits
- Desktop builds are **unsigned** (Windows x64) or **ad hoc integrity signed only** (macOS Apple silicon). The Android APK is **debug-signed for testing** (package `io.github.piyushambhore.universalremote`, `versionCode 18`, same debug cert as `v0.7.x`/`v0.8.0`). No Play Store release.
- Microsoft Store public beta packaging (`v0.7.1.0`) remains separate and unchanged.
- Saved trusted devices, UDP/BLE nearby discovery, view-only screen sharing, and experimental BLE HID are **not** included in `v0.8.1` (they live in separate preview candidate `v0.8.8`).
- Automated CI runs on Windows, macOS, Ubuntu, and Android JVM. Full physical re-verification on Android→Windows, Android→macOS, and iPhone/Chrome PWAs remains open.

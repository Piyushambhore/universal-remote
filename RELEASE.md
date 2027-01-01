# Universal Remote v0.9.2 • Minimize tray opt-in & immersive Desktop

Read `SETUP.md` before installing and verify every download against `SHA256SUMS.txt`.

## What changed in v0.9.2
- **Windows minimize opt-in + system tray indicator:** Minimizing the host window no longer forces a disconnect when you check **Keep session active when minimized (shows system tray indicator)** (unchecked by default). During an approved session, a visible tray icon provides **Restore window**, **Stop screen streaming**, and **Disconnect & Stop**. If the tray icon cannot be shown, the session fails closed. Close, lock, logoff, sleep, and bound network loss always end access immediately.
- **Android Live Desktop Show/Hide Controls:** Tap the **Hide controls** (eye-off) button in the bottom floating toolbar to clear all overlays, leaving only a compact safe-area `Controls` + `×` quick-disconnect handle that does not block desktop pointer input.
- **True immersive `Fit` / `Fill` viewport + coordinate mapping:** Status and navigation bars hide cleanly while viewing Live Desktop (`BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`) and restore on exit. Toggle between **Fit** (entire monitor, no distortion, ignores letterbox touches) and **Fill** (edge-to-edge crop with accurate pan clamped to image overflow). Touch coordinates map accurately across aspect ratios, orientation, zoom (`1×–4×`), and pan.
- Preserves Device Hub, expandable controller sheet, right-click (`rclick`), live keyboard (`Type` + `Esc`), media, presentation, and secure QR pairing.

## Truthful signing & scope limits
- Desktop builds are **unsigned** (Windows x64) or **ad hoc integrity signed only** (macOS Apple silicon). Respect operating system warnings.
- The Android APK is **debug-signed for testing** (`io.github.piyushambhore.universalremote`, `versionCode 21`, same debug key as `v0.7.x`–`v0.9.1`). Permissions: `INTERNET` + optional `CAMERA` only. No Play Store release.
- Remote Desktop streams unlocked, awake **Windows hosts** using adaptive `gdiplus.dll` MJPEG/JPEG. Each session requires fresh QR + 6-digit desktop consent.
- Microsoft Store public beta packaging (`v0.7.1.0`) remains separate and unchanged.
- Automated CI covers Windows, macOS, Ubuntu Playwright, and Android JVM/lint/APK builds. Live physical testing of tray minimize and immersive insets on Nothing Phone 3a Pro remains open.

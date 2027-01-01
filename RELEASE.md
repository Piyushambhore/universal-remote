# Universal Remote v0.9.1 • Device Hub & Windows Remote Desktop

Preview prerelease. Read `SETUP.md` before installing and verify every download against `SHA256SUMS.txt`.

## What changed in v0.9.1
- **Windows PC → Android Remote Desktop (`desktop1`):** Explicit opt-in on Windows (`Allow Remote Desktop` checkbox, unchecked by default) with explicit monitor selection, live `gdiplus.dll` adaptive JPEG stream over a dedicated single-use pinned-TLS WSS channel (`/v1/video`, ack-paced latest-frame backpressure), and normalized `abs` (`0..10000`) pointer mapping strictly inside the chosen monitor.
- **Android Device Hub UI:** Matte near-black graphite device hub, neutral `Not streaming` placeholder when no authorized live stream is active, prominent `Open desktop` button, and a floating **Controller** capsule that expands into a unified bottom sheet (trackpad, genuine `Left click` / `Right click` (`rclick`), media/volume bar, and inline `Keyboard`, `Media`, `Present`, `Desktop` mode bar).
- **Live Desktop screen (full-screen / landscape):** Edge-to-edge live desktop canvas with pinch-zoom (`1×–4×`), pan, tap-click, hold-drag, floating translucent status pill, and floating toolbar (keyboard, trackpad/cursor, fit, zoom, disconnect). Activity rotation preserves the live session without dropping.
- **Windows Host dark theme:** Matching matte dark graphite theme (`ThemeVariant.Dark`) while keeping explicit approval warnings, `Stop screen streaming`, lock/minimize protections, and sanitized `last-session.log` intact.
- **Genuine `rclick` & `esc`:** Added right-click and Escape key support on Windows and macOS adapters.
- **Zero reverse phone-to-PC streaming:** Experimental phone-screen-on-PC prototypes remain excluded.

## Truthful scope, signing & testing limits
- Desktop builds are **unsigned** (Windows x64) or **ad hoc integrity signed only** (macOS Apple silicon). The Android APK is **debug-signed for testing** (`io.github.piyushambhore.universalremote`, `versionCode 20`, same debug cert as `v0.7.x`–`v0.9.0`). Permissions: `INTERNET` + optional `CAMERA` only.
- Remote Desktop streams unlocked, awake **Windows hosts only** using adaptive `gdiplus.dll` MJPEG/JPEG (not H.264/MediaCodec). Each session requires fresh QR + 6-digit desktop consent.
- Microsoft Store public beta packaging (`v0.7.1.0`) remains separate and unchanged.
- Automated CI covers Windows, macOS, Ubuntu Playwright, and Android JVM unit/lint/APK builds. Physical device testing on Nothing Phone 3a Pro and macOS hardware remains open.

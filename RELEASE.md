# Universal Remote v0.9.5 • Keep-awake opt-in, desktop scroll, keyboard & pause fixes

Read `SETUP.md` before installing and verify every download against `SHA256SUMS.txt`.

## What changed since v0.9.2
- **AC-only keep-awake opt-in (`v0.9.5`, OFF by default):** Check **Keep PC awake during approved session (plugged in)** on Windows to hold `PowerRequestSystemRequired` only (never `DISPLAY_REQUIRED`). Releases immediately on disconnect, pause, revoke, lock, AC removal, process exit, expiry, or power change. Includes a read-only `powercfg` snapshot and manual Power Options guide (never changes global lid, sleep, battery, or lock settings).
- **Clean lid-closed capture handling (`v0.9.5`):** If lid close or display power-off disables capture, `/v1/video` closes cleanly with `capture-unavailable` and no stale frame while controller input remains active.
- **Auto-keyboard & IME reliability (`v0.9.3`–`v0.9.4`):** Windows UI Automation probe returns only a boolean (`Edit`/`Document`/`ComboBox`, enabled, not password, not read-only) with settle retry (`80ms` + `140ms`) across Chrome/Search focus transitions. Android adds `Auto keyboard` setting, `WindowInsetsCompat` IME show, `.imePadding()`, and a manual `Type` fallback button.
- **Bounded 60s background app-switch pause/resume (`v0.9.3`–`v0.9.4`):** Switching Android apps briefly while unlocked pauses capture/input, releases held drag/keys, and resumes the authenticated session + Live Desktop on return within 60 seconds (capped by session expiry). Fails closed immediately on screen lock, screen-off, process death, revoke, Wi-Fi loss, or expiry.
- **Live Desktop scrolling & nonfatal blocked input (`v0.9.3`–`v0.9.4`):** Pure `GestureArbitrator` adds natural 2-finger vertical scrolling alongside pinch-zoom, plus accessible `↑` / `↓` fallback buttons. Recoverable blocked input (Settings / Control Panel) stays alive with a visible notice; unsafe states (`secure-desktop`, `session-locked`, `power-change`, `network-changed`, `safety-unknown`) fail closed with exact reasons.
- **Version negotiation (`X-UR-Proto: 2`):** Host emits `editable` / `blocked` only to negotiated `v0.9.4+` clients.
- **Private VPN/overlay docs:** Documents optional owner-managed RFC 1918 VPN usage in `docs/PRIVATE-VPN-TRANSPORT.md` (no public listeners, relays, or port forwarding).
- Preserves Device Hub, expandable controller sheet, right-click (`rclick`), `Esc`, media, presentation, opt-in minimize tray/Stop, immersive `Fit`/`Fill`, and hideable overlays.

## Truthful signing & scope limits
- Desktop builds are **unsigned** (Windows x64) or **ad hoc integrity signed only** (macOS Apple silicon). Respect operating system warnings.
- The Android APK is **debug-signed for testing** (`io.github.piyushambhore.universalremote`, `versionCode 24`, same debug key as `v0.7.x`–`v0.9.2`). Permissions: `INTERNET` + optional `CAMERA` only. No Play Store release.
- Remote Desktop streams unlocked, awake **Windows hosts** using adaptive `gdiplus.dll` MJPEG/JPEG. Install matching `0.9.5` Windows and Android builds together.
- Wi-Fi wake / Wake-on-LAN and control during actual Windows Sleep remain **unsupported**.
- Microsoft Store public beta packaging (`v0.7.1.0`) remains separate and unchanged.
- Automated CI covers Windows, macOS, Ubuntu Playwright, and Android JVM/lint/APK builds. Physical validation of HP Victus closed-lid `Do nothing` behavior, thermal ventilation, real Chrome/Windows Search IME typing, and Nothing OS background pause/resume remains open.

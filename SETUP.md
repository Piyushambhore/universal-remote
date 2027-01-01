# Universal Remote 0.7.9

Use your own unlocked computer and phone on trusted private Wi-Fi. Keep the host visible. The [public demo](https://universal-remote.pages.dev/) cannot pair. Only the local desktop host can control anything.

## Android native app (direct Wi-Fi, no CA certificate)

1. Use the review builds from the candidate worktree. Verify the SHA-256 values before installation.
2. Use the Windows x64 MSI or portable ZIP. Use the Android test APK. The Windows package is unsigned. The APK uses a test certificate. Stop if your security policy blocks installation. No macOS package has been verified for this candidate.
3. Open **Universal Remote** on your computer. Select your private Wi-Fi IPv4 address (not `127.0.0.1` for a real phone). Leave **Android app** selected.
4. Choose 15 minutes, 30 minutes, 1 hour or Until disconnect. Select **Pair**. The host uses a protected per-host RSA-2048 TLS identity stored only for your user account (DPAPI-encrypted + owner-only ACLs on Windows; `0700`/`0600` on macOS). You can replace it anytime with **Rotate host identity**.
5. Open **Universal Remote** on Android. Enter a device name (1–24 ASCII characters) and tap **Scan QR code**. If you deny camera permission, expand **Enter pairing details manually** and copy the endpoint, SPKI pin, certificate pin and 22-character key shown on the desktop.
6. The app pins strictly to both the leaf certificate SHA-256 and SPKI SHA-256, checks validity dates, key strength and exact IP SAN, and refuses plaintext `http://`/`ws://`, public IPs, wrong pins and expired QR codes.
7. Type the six digits shown on the phone into the desktop window within 45 seconds and select **Approve this phone**.
8. Backgrounding the Android app, tapping **Disconnect**, minimizing/closing the desktop window or pressing **Disconnect** immediately ends the session. Every reconnect requires a fresh QR and fresh approval.

## Use the Android controller

- Swipe to move. Tap to click. Scroll with two fingers. Hold still for 0.4 seconds, then move to drag. Release to drop. A stalled drag can stop the session.
- Select a field on the computer. Select **Type**. Tap the keyboard area. Check the field before you type. Avoid passwords. Input goes to the focused control.
- Wait for **Ready to type**. Committed text goes directly to the computer. No Send button is required. Use Backspace to correct one position. An unsupported correction stops the editor. Check the computer before you start again.
- Tap Shift before an arrow or Tab. Copy, Paste and Undo use the computer shortcuts. The app cannot read clipboard contents. Previous and Next send Page Up and Page Down. Support depends on the focused program.
- After a click, select the new field and tap the keyboard area again. If focus changes or the connection fails, check what the computer received. No text is retried.
- Disconnect to stop access. Each new session requires a fresh code and approval. Older clients keep the 15-minute limit. Live typing requires both candidate apps.

## Browser / iPhone PWA (trusted HTTPS)

1. On the desktop, select **iPhone or Android browser**.
2. Provide your existing trusted, dedicated RSA server certificate (2048+ bits) with an exact DNS or IP Subject Alternative Name and a password-protected PFX. Keep the private key on the desktop.
3. Select **Pair**. Scan the `https://` QR in iPhone Safari (**Share → Add to Home Screen**) or Android Chrome (**Install app**). If the browser displays a certificate warning, stop.
4. Enter a phone label, tap **Request access**, type the six digits into the desktop window and select **Approve this phone**.

## All six routes

| Phone → computer | Desktop | Phone |
|---|---|---|
| Android native → Windows | Windows x64 MSI | `Universal-Remote-0.7.9-android-test.apk` (direct Wi-Fi) |
| Android native → macOS | Apple silicon DMG | `Universal-Remote-0.7.9-android-test.apk` (direct Wi-Fi) |
| Android Chrome PWA → Windows | Windows x64 MSI | Chrome + trusted HTTPS PFX |
| iPhone Safari PWA → Windows | Windows x64 MSI | Safari + trusted HTTPS PFX |
| Android Chrome PWA → macOS | Apple silicon DMG | Chrome + trusted HTTPS PFX |
| iPhone Safari PWA → macOS | Apple silicon DMG | Safari + trusted HTTPS PFX |

On Mac, review **System Settings → Privacy & Security → Accessibility** and local network permission. Grant access only to Universal Remote, then relaunch. Respect Gatekeeper. Intel Macs need a local source build.

## Removal

- Windows MSI: **Settings → Apps → Installed apps → Universal Remote → Uninstall**. Optional per-host identity file lives at `%LOCALAPPDATA%\UniversalRemote\identity\`.
- macOS DMG: close the app, revoke Accessibility permission, remove `Universal Remote.app` from Applications. Optional per-host identity file lives at `~/.config/UniversalRemote/identity/`.
- Android APK: uninstall **Universal Remote** from Android settings. No pairing secrets or session state are persisted on disk.

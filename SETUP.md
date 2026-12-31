# Universal Remote 0.7.0

Use your own unlocked computer and phone on trusted private Wi-Fi. Keep the host visible. The [public demo](https://universal-remote.pages.dev/) cannot pair. Only the local desktop host can control anything.

## Android native app (direct Wi-Fi, no CA certificate)

1. Download the desktop installer for your computer and `Universal-Remote-0.7.0-android-test.apk` for Android from the [v0.7.0 release](https://github.com/Piyushambhore/universal-remote/releases/tag/v0.7.0). Verify every SHA-256 against `SHA256SUMS.txt`.
2. Note: the Android APK is a debug-signed testing build (no Play Store release, no production signing claim). Desktop builds have no trusted publisher signature or Apple notarization. If OS security policy blocks installation, stop.
3. Open **Universal Remote** on your computer. Select your private Wi-Fi IPv4 address (not `127.0.0.1` for a real phone). Leave **Android app · direct Wi-Fi (no CA needed)** selected.
4. Select **Start pairing**. The host uses a protected per-host RSA-2048 TLS identity stored only for your user account (DPAPI-encrypted + owner-only ACLs on Windows; `0700`/`0600` on macOS). You can replace it anytime with **Rotate host identity**.
5. Open **Universal Remote** on Android. Enter a device name (1–24 ASCII characters) and tap **Scan desktop QR code**. If you deny camera permission, expand **Enter pairing details manually** and copy the endpoint, SPKI pin, certificate pin and 22-character key shown on the desktop.
6. The app pins strictly to both the leaf certificate SHA-256 and SPKI SHA-256, checks validity dates, key strength and exact IP SAN, and refuses plaintext `http://`/`ws://`, public IPs, wrong pins and expired QR codes.
7. Type the six digits shown on the phone into the desktop window within 45 seconds and select **Trust for this session**.
8. Backgrounding the Android app, tapping **Disconnect**, minimizing/closing the desktop window or pressing **Revoke and stop** immediately ends the session. Every reconnect requires a fresh QR and fresh approval.

## Browser / iPhone PWA (trusted HTTPS)

1. In step 2 on the desktop window, select **Browser / iPhone PWA · trusted HTTPS**.
2. Provide your existing trusted, dedicated RSA server certificate (2048+ bits) with an exact DNS or IP Subject Alternative Name and a password-protected PFX. Keep the private key on the desktop.
3. Select **Start pairing**. Scan the `https://` QR in iPhone Safari (**Share → Add to Home Screen**) or Android Chrome (**Install app**). If the browser displays a certificate warning, stop.
4. Enter a phone label, tap **Request access**, type the six digits into the desktop window and select **Trust for this session**.

## All six routes

| Phone → computer | Desktop | Phone |
|---|---|---|
| Android native → Windows | Windows x64 MSI | `Universal-Remote-0.7.0-android-test.apk` (direct Wi-Fi) |
| Android native → macOS | Apple silicon DMG | `Universal-Remote-0.7.0-android-test.apk` (direct Wi-Fi) |
| Android Chrome PWA → Windows | Windows x64 MSI | Chrome + trusted HTTPS PFX |
| iPhone Safari PWA → Windows | Windows x64 MSI | Safari + trusted HTTPS PFX |
| Android Chrome PWA → macOS | Apple silicon DMG | Chrome + trusted HTTPS PFX |
| iPhone Safari PWA → macOS | Apple silicon DMG | Safari + trusted HTTPS PFX |

On Mac, review **System Settings → Privacy & Security → Accessibility** and local network permission. Grant access only to Universal Remote, then relaunch. Respect Gatekeeper. Intel Macs need a local source build.

## Removal

- Windows MSI: **Settings → Apps → Installed apps → Universal Remote → Uninstall**. Optional per-host identity file lives at `%LOCALAPPDATA%\UniversalRemote\identity\`.
- macOS DMG: close the app, revoke Accessibility permission, remove `Universal Remote.app` from Applications. Optional per-host identity file lives at `~/.config/UniversalRemote/identity/`.
- Android APK: uninstall **Universal Remote** from Android settings. No pairing secrets or session state are persisted on disk.

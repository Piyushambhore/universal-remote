# Universal Remote

[Try the public simulation](https://universal-remote.pages.dev/) · [Downloads and version history](https://github.com/Piyushambhore/universal-remote/releases) · [Set up your desktop](SETUP.md)

Control your own computer from a native Android app or an installable mobile web app on your private Wi-Fi. Start an approved session from the visible desktop window. The public Pages site is an isolated demo with no control service.

## Version history

| Version | Distribution |
|---|---|
| 0.7.0 preview | Windows x64 MSI/ZIP, Apple silicon DMG/TAR.GZ and native Android testing APK (direct Wi-Fi, no CA install needed). See [releases](https://github.com/Piyushambhore/universal-remote/releases) for published builds. |
| [0.5.0](https://github.com/Piyushambhore/universal-remote/releases/tag/v0.5.0) | Desktop window installers (Windows x64 MSI/ZIP, Apple silicon DMG/TAR.GZ) and trusted-HTTPS PWA controller. |
| [0.1.0](https://github.com/Piyushambhore/universal-remote/releases/tag/v0.1.0) | First preview. Terminal host and portable packages. Original tag, names and checksums retained. |

## First session

### Android app (direct Wi-Fi, no CA certificate required)

1. Install the desktop host (Windows MSI or macOS DMG) and open Universal Remote.
2. Install the `Universal-Remote-0.7.0-android-test.apk` testing build on Android.
3. Select the computer's private Wi-Fi IPv4 address. Keep **Android app · direct Wi-Fi (no CA needed)** selected.
4. Select **Start pairing**. Scan the v2 QR code inside the Android app (or enter the endpoint, SPKI pin, certificate pin and 22-character key manually if camera permission is denied).
5. Enter the six digits shown on the phone into the desktop window and select **Trust for this session**.
6. Move, click, scroll, type plain text, control playback/volume or open Calculator. Press **Revoke and stop** or **Disconnect** when finished.

### Browser / iPhone PWA (trusted HTTPS)

Switch step 2 on the desktop window to **Browser / iPhone PWA · trusted HTTPS**. Provide your dedicated trusted RSA server PFX with matching SAN and scan the HTTPS QR in iPhone Safari or Android Chrome, matching the `v0.5.0` flow.

The host starts stopped. Closing or minimizing it ends access. Pair again after disconnect. There is no automatic startup, OS certificate installation, firewall change, relay or cloud control path.

| Route | Automated coverage | Physical verification |
|---|---|---|
| Android native → Windows | Kotlin/JVM pinned TLS + protocol unit tests, Windows host tests and MSI CI | Pending |
| Android native → macOS | Kotlin/JVM pinned TLS + protocol unit tests, Swift adapter load in Mac CI | Pending |
| Android Chrome PWA → Windows | Chromium mobile profile and Windows mock host | Pending |
| iPhone Safari PWA → Windows | WebKit mobile profile and Windows mock host | Pending |
| Android Chrome PWA → macOS | Chromium mobile profile and Swift adapter load in Mac CI | Pending |
| iPhone Safari PWA → macOS | WebKit mobile profile and Swift adapter load in Mac CI | Pending |

## Build and verify

Use .NET 10 SDK, Python 3, Node 24/npm, Java 17 and Android SDK 35.

    dotnet restore Host --locked-mode
    dotnet run --project Tests
    npm ci --ignore-scripts
    npx playwright install chromium webkit
    npm test
    gradle -p android testDebugUnitTest lintDebug assembleDebug

On Windows run `./windows/Package.ps1` with PowerShell 7. On macOS run `bash mac/build.sh`. Publish only the static files inside `site` to Cloudflare Pages. Never publish `Host`, `android`, certificates, keystores or runtime state there.

[Architecture and protocol](architecture.md) · [Threat model](threat-model.md) · [Acceptance tests](ACCEPTANCE.md) · [Release notes](RELEASE.md)

MIT licensed. The icons and UI are original. Distribution packages include runtime, Avalonia, SkiaSharp, HarfBuzzSharp and QR library notices. Playwright, JUnit and BouncyCastle (test-only) are test dependencies.

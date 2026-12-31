# Universal Remote

[Try the public simulation](https://universal-remote.pages.dev/) · [Downloads and version history](https://github.com/Piyushambhore/universal-remote/releases) · [Set up your desktop](SETUP.md)

Control your own computer from an installable mobile web app. The computer hosts the actual controller over HTTPS on your private network. Start an approved session from its visible window. The public Pages site is an isolated demo with no control service.

## Version history

| Version | Distribution |
|---|---|
| 0.5.0 preview | Windows x64 per-user MSI and portable ZIP. Apple silicon DMG and portable archive. See [releases](https://github.com/Piyushambhore/universal-remote/releases) for published builds. |
| [0.1.0](https://github.com/Piyushambhore/universal-remote/releases/tag/v0.1.0) | First preview. Terminal host and portable packages. Original tag, names and checksums retained. |

## First session

1. Install the desktop host. Open Universal Remote.
2. Select the private Wi-Fi address. Use a dedicated trusted RSA server PFX with a matching name. Keep the key on the desktop.
3. Select Start pairing. Scan the QR in Android Chrome or iPhone Safari. Request access.
4. Enter the phone’s six digits in the desktop window. Check the label and select Trust for this session.
5. Move, click, scroll, send plain text, control playback and volume or open Calculator. Press Revoke and stop when finished.

The host starts stopped. Closing or minimizing it ends access. Pair again after disconnect. There is no automatic startup, certificate installation, firewall change or cloud control path. Do not bypass security warnings. Real phone use requires a certificate already trusted by both endpoints. The simulation works without it.

| Route | Automated coverage | Physical verification |
|---|---|---|
| Android → Windows | Chromium mobile profile and Windows mock host | Pending |
| iPhone → Windows | WebKit mobile profile and Windows mock host | Pending |
| Android → macOS | Chromium mobile profile and Swift adapter load in Mac CI | Pending |
| iPhone → macOS | WebKit mobile profile and Swift adapter load in Mac CI | Pending |

## Build and verify

Use the .NET 10 SDK, Python 3, Node 24 and npm.

    dotnet restore Host --locked-mode
    dotnet run --project Tests
    npm ci --ignore-scripts
    npx playwright install chromium webkit
    npm test

On Windows use PowerShell 7 to run `./windows/Package.ps1`. On macOS install Xcode command line tools and run `bash mac/build.sh`. The packaging scripts use the project-local dist directory. CI tests installation in disposable runners. Publish only the six static files inside site to the separate Cloudflare Pages project. Never publish Host, certificates or runtime state there.

[Architecture and protocol](architecture.md) · [Threat model](threat-model.md) · [Acceptance tests](ACCEPTANCE.md) · [Release notes](RELEASE.md)

MIT licensed. The icons and UI are original. Distribution packages include runtime, Avalonia, SkiaSharp, HarfBuzzSharp and QR library notices. Playwright is a test dependency.

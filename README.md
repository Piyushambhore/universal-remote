# Lucky Remote Universal

[GitHub repository](https://github.com/Piyushambhore/universal-remote) · [Download v0.1.0](https://github.com/Piyushambhore/universal-remote/releases/tag/v0.1.0) · [Verified platform builds](https://github.com/Piyushambhore/universal-remote/actions/runs/53034802288)

A phone-sized remote for your own Windows PC or Mac. The computer runs a visible, foreground host. Your phone opens a local HTTPS page. A single-use QR and desktop approval authorize one connection.

**0.1.0 is an early preview.** Read [Setup](SETUP.md) and the [threat model](threat-model.md) before use. A trusted RSA certificate is required for a real phone. A private network alone does not establish trust.

| Route | Evidence in this checkout | Still to verify |
|---|---|---|
| Android → Windows | Chromium mobile fixture, Windows x64 mock host | Physical Chrome, TLS, install, real input |
| iPhone → Windows | WebKit mobile fixture, Windows x64 mock host | Physical Safari, TLS, install, real input |
| Android → macOS | Chromium mobile fixture, macOS CI with Swift adapter load | Physical phone, TLS, install and native events |
| iPhone → macOS | WebKit mobile fixture, macOS CI with Swift adapter load | Physical phone, TLS, install and native events |

The pad moves and clicks. A separate strip scrolls. Send up to 80 UTF-16 units of text to the focused app. Play or pause, adjust volume, mute or open Calculator. The controller displays desktop platform, connection state and time remaining. Session identity consists of a phone label and a one-time in-person challenge. No long-lived trust list is stored.

## Build and test

Use .NET 10 SDK, Node 24 and npm. Run these from the checkout.

    dotnet restore Host --locked-mode
    dotnet run --project Tests
    npm ci --ignore-scripts
    npx playwright install chromium webkit
    npm test

Windows PowerShell 7: run `./windows/Package.ps1`. The script publishes the x64 ZIP, extracts it, installs it into an isolated test directory and runs the installed executable with a mock adapter. On a Mac run `bash mac/build.sh`. See [setup](SETUP.md) for requirements and first use. Build outputs go to dist. No installation step activates a listening service.

[Architecture and wire format](architecture.md) · [Acceptance checks](ACCEPTANCE.md) · [Release notes](RELEASE.md)

MIT licensed. The icons and controller are original. QRCoder is distributed under its [MIT license](LICENSE-QRCoder.txt). Packages include .NET notices. Playwright is a test dependency.

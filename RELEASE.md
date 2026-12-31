# Lucky Remote Universal v0.1.0 • early preview

One Midnight Glass phone controller, one approved desktop session. QR pairing, touch pointer, click, scroll, plain text, media, volume, Calculator and session status. No backend account. No telemetry.

**Read SETUP.md first.** You need a trusted RSA server certificate and a private network. Both archives are self-contained. Check SHA256SUMS.txt before use. The Windows x64 ZIP is unsigned. Run Lucky.exe --self-test first. For Mac, match the archive to your CPU (osx-arm64 for Apple silicon, osx-x64 for Intel). Extract it, open the Lucky directory and run ./Lucky --self-test. Only the CI runner architecture is included. The Mac build has no Developer ID signature or notarization. Respect OS warnings. See SETUP.md for building locally. Keep the host visible and press Ctrl+C to stop.

Windows tests use synthetic actions. Chromium and WebKit tests use mobile profiles and a mock peer. Physical Android and iPhone connections to Windows and Mac, certificate provisioning, PWA installation, real input and media delivery remain unverified. CI compiled and loaded the Swift adapter. The automated tests send no real input.

Grant access only to your own phone. Pointer and text input can affect any focused app. There is no screen sharing, clipboard, file transfer, power control, arbitrary command endpoint, unattended access or remote relay. One connection lasts at most 15 minutes. A dropped session requires fresh pairing.

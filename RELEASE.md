# Lucky Remote Universal v0.1.0 • early preview

One Midnight Glass phone controller, one approved desktop session. QR pairing, touch pointer, click, scroll, plain text, media, volume, Calculator and session status. No backend account. No telemetry.

**Read SETUP.md first.** You need a trusted RSA server certificate and a private network. The Windows x64 ZIP is self-contained and unsigned. Check SHA256SUMS.txt before use. Run Lucky.exe --self-test first. Keep the host visible and press Ctrl+C to stop.

Windows tests use synthetic actions. Chromium and WebKit tests use mobile profiles and a mock peer. Physical Android and iPhone connections to Windows and Mac, certificate provisioning, PWA installation, real input and media delivery remain unverified. The Swift adapter is supplied as source. No verified Mac installer is included.

Grant access only to your own phone. Pointer and text input can affect any focused app. There is no screen sharing, clipboard, file transfer, power control, arbitrary command endpoint, unattended access or remote relay. One connection lasts at most 15 minutes. A dropped session requires fresh pairing.

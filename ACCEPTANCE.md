# Acceptance

## Automated gates

- **Host (.NET 10):** locked restore, build without errors, run `Tests`. Require all 58 protocol/address/session/identity/QR/rate checks and all 4 loopback HTTPS/WSS scenarios (denied consent, desktop revocation, v2 QR pinned TLS incl. wrong pin rejection, full 6-action flow).
- **Windows package:** `windows/Package.ps1 -TestInstall` verifies clean MSI install, synthetic upgrade MSI, uninstall, shortcut, version `0.7.0`, `--check-adapter`, `--self-test` and `--ui-test` (including v2 QR view).
- **macOS package:** `mac/build.sh` verifies Swift adapter compilation, codesign integrity, mounted DMG, `ditto` copy, portable TAR.GZ, `--check-adapter` and `--self-test`.
- **Browser PWA:** `npm test` passes all 8 Playwright tests (Chromium + WebKit mobile profiles + isolated public demo).
- **Android native:** `gradle -p android testDebugUnitTest lintDebug assembleDebug` passes:
  - `PairPayloadTest`: valid v2 QR, private IPv4 ranges, malformed/insecure/plaintext/public-IP/duplicate/expired QRs, manual entry, device label & text validation.
  - `ProtocolTest`: strict state transitions, unapproved command rejection, monotonic sequence, reset blocks replay, malformed/oversized frames, clamping.
  - `PinnedTlsIntegrationTest`: real TLS WebSocket handshake over synthetic BouncyCastle certs — valid pin + all 6 actions + status + bye, wrong cert pin rejected, MITM server rejected with zero frames received, wrong SPKI pin rejected, expired cert rejected, wrong IP SAN rejected, session drop returns Offline and blocks further commands.
- **Release gate:** `verify-release` confirms historical `v0.1.0` stays intact. `publish-07` uploads all 6 `v0.7.0` assets, downloads them back and verifies every SHA-256 against `SHA256SUMS.txt` and GitHub API digests.

## Open physical verification (not yet completed)

Repeat with owner consent on real devices before calling any combination production-ready:
- Android native → Windows (direct Wi-Fi QR scan, manual entry, camera permission denied, wrong pin rejection, all 6 controls, background disconnect, revoke/stop, reconnect)
- Android native → macOS (direct Wi-Fi QR scan, Accessibility permission, all 6 controls, background disconnect)
- Android Chrome PWA → Windows & macOS (trusted HTTPS PFX)
- iPhone Safari PWA → Windows & macOS (trusted HTTPS PFX)

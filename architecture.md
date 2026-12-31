# Architecture

The foreground .NET 10 Avalonia window owns one Kestrel listener, one desktop adapter and one session. It supports two explicit pairing transports over the same strict Protocol 1 WebSocket channel:

1. **Android app · direct Wi-Fi (v2 QR-pinned TLS)** — uses `Host/Identity.cs` to generate a protected per-host RSA-2048 self-signed TLS identity with exact private IPv4 SAN (`CA:false`, `ServerAuthentication` EKU). Windows encrypts the stored PKCS#12 bytes via DPAPI (`crypt32.dll`) with owner-only ACLs; macOS enforces `0700`/`0600` POSIX permissions. No CA certificate is installed into any OS trust store.
2. **Browser / iPhone PWA (trusted HTTPS)** — uses the owner's dedicated trusted RSA server PFX with exact DNS/IP SAN and `https://<host>:8443/#<ticket>` QR.

## Boundaries

- `Host/Program.cs` starts the GUI or synthetic `--self-test` / `--check-adapter` / `--ui-test` checks.
- `Host/Identity.cs` manages the protected per-host TLS identity and computes SHA-256 certificate DER and SPKI pins plus grouped hex fingerprint. Supports `Rotate host identity`.
- `Host/Server.cs` binds explicitly to the selected interface on TCP 8443 (TLS 1.2/1.3 only), enforces exact `Host` and `Origin` headers, private subnet peer restriction, rate limits and zero body/query strings.
- `Host/Protocol.cs` validates every incoming message and encodes canonical v2 pairing QR URIs (`ur://pair?v=2&u=...&s=...&c=...&t=...&e=...`).
- `Host/Desktop.cs` maps validated commands to Win64 `SendInput` or `mac/UniversalRemoteMac.swift`. Unchanged in `v0.7.0`.
- `android/` is a standalone Kotlin + Jetpack Compose + Material 3 app using:
  - `PairPayload.kt`: strict v2 QR URI parser (scheme, exact parameter set, no duplicates, private IPv4 only, `https://` only, canonical base64url pins and ticket, expiry window check) and manual entry builder.
  - `PinnedTls.kt`: app-scoped single-session `OkHttpClient` with custom `X509TrustManager` and `HostnameVerifier` checking validity dates, key strength (RSA >= 2048 or EC >= 256), exact IP/DNS SAN (no wildcards, no CN fallback) and constant-time SHA-256 pins for **both** leaf certificate DER and SPKI. Disables proxies, redirects and retries.
  - `Protocol.kt`: strict Protocol 1 state machine preventing any command before `verify -> approved -> ready -> online`, monotonic sequence numbers, size bounds (1,024 bytes/frame) and bounded outbound queue (`<= 4,096` bytes).
  - `RemoteClient.kt`: single active WebSocket session with 5s heartbeat, 15s timeout, immediate disconnect on error/close/background and zero disk persistence.
  - `QrScannerScreen.kt`: CameraX + ZXing pure on-device QR decoding (in-memory only, no Play Services, no images saved).

## Protocol 1 (unchanged wire semantics)

UTF-8 JSON arrays, max 1,024 bytes, `/v1` WSS only, exact `Host` and `Origin`:

1. Phone sends `[1,"pair",ticket,label]`
2. Host consumes ticket atomically, sends `[1,"verify",digits]` (45s owner entry on desktop)
3. Host sends `[1,"approved",nonce]`; phone echoes `[1,"ready",nonce]` (5s)
4. Host sends `[1,"online",platform,capabilities,900]`
5. Phone sends `[1,sequence,operation,...args]` starting at `1` (`move`, `click`, `scroll`, `text`, `media`, `launch calculator`, `status`, `bye`).

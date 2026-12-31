# Threat model

Protect control of the unlocked desktop, typed content, pairing material and per-host/server private keys. Assume an honest owner with physical access to both endpoints. Treat LAN peers, websites, device labels, QR codes, requests and incoming frames as untrusted.

| Threat | Controls and limits |
|---|---|
| LAN interception / MITM | TLS 1.2/1.3 only. **Direct Android mode:** app-scoped out-of-band QR pinning verifies BOTH leaf certificate DER SHA-256 and SPKI SHA-256 in constant time, validity window, key strength (>=2048 RSA / >=256 EC) and exact IP SAN. Never accepts all certificates, never disables hostname checks, never installs a CA. **Browser/PWA mode:** exact certificate SAN, desktop chain check and normal browser trust. No HTTP/WS fallback. |
| Malformed / replayed QR | Strict parser enforces exact `ur://pair?v=2` scheme, exact required keys, no duplicate/unknown keys, private IPv4 only, `https://` only, canonical 32-byte pins, 16-byte ticket and future expiry (`<= 600s` skew). Tickets are single-use on the host and expire in 120s. |
| Host identity storage | Per-host RSA-2048 key stays on the desktop. Windows encrypts stored PKCS#12 bytes with DPAPI + owner-only ACLs. macOS enforces `0700`/`0600` POSIX permissions and refuses group/world-readable files. Owner can rotate identity at any time. |
| Internet exposure | Default loopback, explicit private IPv4 binding, source subnet filter, no proxy headers, `Proxy.NO_PROXY` on Android, no relay, discovery, UPnP or public ports. |
| Cross-site / rebinding | Exact `Host`, mandatory exact WSS `Origin`, read-only asset GETs, no cookies, no query strings, restrictive CSP. |
| Replay and race | Single atomic claim, fresh post-consent nonce challenge, monotonic sequence per WSS connection, fail-closed disconnect on drop or backgrounding, no auto-reconnect, no persisted secrets on Android. |
| Resource exhaustion | 16 HTTP connections, 4 upgrades, bounded headers/frames (1,024 bytes), Android outbound queue capped at 4,096 bytes, rate buckets per connection and action. |
| Android permissions & signing | Manifest requests only `INTERNET` and optional `CAMERA` (`required="false"`). `allowBackup="false"`, `usesCleartextTraffic="false"`, base network security config forbids cleartext. Manual entry works if camera is denied. No private signing keys committed or published; testing APK is debug-signed in CI. |
| Input abuse | Strict operation/argument allowlist. No shell, scripts, clipboard, screen capture, file transfer or power API. Owner consent still grants broad UI control inside focused apps. |

## Owner responsibilities

Keep both endpoints updated. Use the host as a normal user only. Close sensitive apps. Verify the 6-digit code and device label on the actual phone. Revoke before lock, sleep, network changes or leaving the keyboard. Do not bypass OS security warnings. No external security audit or physical-device certification has been performed.

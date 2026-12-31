# Threat model

Protect control of the unlocked desktop, typed content, pairing material and certificate private key. Assume an honest owner with physical access to both endpoints and a trusted computer. Treat LAN peers, websites, device labels, requests and incoming frames as untrusted.

| Threat | Controls and limits |
|---|---|
| LAN interception | TLS 1.2/1.3, exact certificate SAN, desktop chain check and normal browser trust. No HTTP fallback. The fixture client pins only its freshly generated loopback identity. |
| Internet exposure | Default loopback, explicit private IPv4 selection, source prefix restriction, no proxy headers, relay, discovery or UPnP. The app cannot detect router NAT or tunnels. Never forward or proxy the port. |
| Cross-site requests and rebinding | Exact Host, mandatory exact WSS Origin, read-only asset GETs, no cookies or bearer query strings, no CORS, same-origin resource policy and restrictive CSP. No state-changing HTTP route. |
| Pairing theft | Two-minute random ticket in a fragment, immediately removed by JavaScript. One claimant only. Owner enters the digits shown by their phone. No automatic reconnection. A QR reader or screen recording may retain the ticket until it expires. |
| Replay and race | Single atomic claim. Fresh post-consent challenge. Monotonic sequence per WSS connection. Stop, denial or disconnect invalidates the session. Revocation cannot undo an action already delivered to the OS. |
| Resource exhaustion | 16 HTTP connections and four upgrades, handshake and header deadlines, bounded request and frame sizes, six initial pairing attempts then one per ten seconds, global and per-action rate limits. A local peer can still cause denial of service. |
| Input abuse | Strict operation and argument allowlist. No arbitrary paths, shell, scripts, clipboard, capture, files or power API. Owner consent grants broad pointer and text control. An approved malicious phone could operate existing desktop apps, including a terminal, through the UI. |
| Accidental disclosure | No app telemetry or frame logging. No stored pairing state or content. Keep passwords out of the phone text field. Protect the server PFX separately. Browser keyboards, system logs and operating system reports are outside the host's control. |

## Owner responsibilities

Keep both endpoints updated. Use the host as a normal user only. Close sensitive apps. Use a dedicated trusted DNS name and private Wi-Fi. Check the label and digits on the actual phone. Revoke before lock, sleep, network changes or leaving the keyboard. Do not leave a session unattended. Select Revoke and stop, close the window or disconnect on the phone. If the server key is compromised, revoke and replace its certificate.

The host does not authenticate a persistent hardware identity. Confirmation proves physical access to the displayed challenge. Device names are self-reported. Permission prompts, secure desktops, protected apps, media routing and input methods may prevent delivery. No external security audit or real-device certification has been performed.

Design references include the [OWASP WebSocket guidance](https://cheatsheetseries.owasp.org/cheatsheets/WebSocket_Security_Cheat_Sheet.html), [Windows SendInput](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-sendinput) and [Apple CGEvent](https://developer.apple.com/documentation/coregraphics/cgevent).

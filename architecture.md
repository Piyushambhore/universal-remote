# Architecture

The foreground .NET 10 Avalonia window owns one Kestrel listener, one desktop adapter and one session. The six embedded controller resources have exact paths. The responsive PWA uses native Pointer Events, a web manifest and no third-party runtime. It needs a live host. There is no service worker, database, discovery, remote relay or login account.

## Boundaries

- Program.cs starts the GUI. HostWindow.cs validates the certificate, displays a short-lived QR and presents the owner confirmation and stop controls. Minimizing or closing cancels the session. No scheduled tasks or background service.
- Server.cs binds explicitly to a selected interface and serves HTTPS and WSS on TCP 8443. The self-test binds only to a random loopback port and pins a disposable server certificate in an isolated client. It always uses Smoke as its adapter.
- Protocol.cs validates each message before dispatch. Session serializes input. No action queue or second controller is admitted. Rate budgets are small token buckets.
- Desktop.cs maps validated actions to Win64 SendInput or a narrow Swift library interface. Calculator is a fixed system path on both operating systems. Swift checks Accessibility before posting CoreGraphics and system-defined media events. Dispatch errors close the socket.
- web/app.js sends pointer deltas at most once per 28 ms, observes the WebSocket buffer and limits controls to announced capabilities. The tab disconnects on hide, network loss or heartbeat failure.

## Protocol 1

Use UTF-8 JSON arrays in single text messages of at most 1,024 bytes. No compression or binary frames. Connect to /v1. The Host and Origin must exactly match the advertised authority and HTTPS origin.

1. Phone sends `[1,"pair",ticket,label]`. The ticket is a one-time 128-bit base64url value. The device label uses 1–24 ASCII letters, digits, spaces, underscores or dashes and starts with an alphanumeric character.
2. The desktop consumes the ticket atomically and sends `[1,"verify",digits]`. Enter the six digits in the desktop window within 45 seconds. Denial ends the host.
3. The desktop sends `[1,"approved",nonce]`. Echo compact JSON `[1,"ready",nonce]` within five seconds. This fresh 128-bit value prevents buffered pre-approval commands from taking effect.
4. The desktop sends `[1,"online",platform,capabilities,900]`. The current adapters announce pointer, text, media and calculator. Both sides use protocol 1. Unsupported versions are rejected.
5. Send `[1,sequence,operation,...arguments]` starting at integer 1. Increment by exactly one. A stale number, gap or invalid field ends the session.

| Operation | Arguments |
|---|---|
| move | Two integers from −100 to 100 |
| click | None, primary button |
| scroll | Integer from −5 to 5 |
| text | 1–80 UTF-16 units, no controls or line separators |
| media | One of toggle, up, down, mute |
| launch | Only calculator |
| status | None. Response is `[1,"status",secondsLeft]` |
| bye | None. Spend the session and stop |

Send status every five seconds. The host ends the session after 20 seconds without incoming traffic or 15 minutes total. It admits 50 messages/s with a burst of 40. Text allows two sends/s, media five/s and launch one per ten seconds. A restricted operation above its own budget is skipped with `[1,"slow"]`. A general input overrun closes the session. Native event delivery is best effort. Status confirms connectivity, never the result of an operating system action.

# Universal Remote 0.7.9 review candidate

This build is for testing. See SETUP.md. No release or Store submission is authorized.

The Android app adds live typing, shortcut keys, adaptive pointer gain, two-finger scrolling and hold-to-drag.
The desktop owner selects the access duration before pairing. Keep the computer unlocked and the owner window visible.

## Compatibility and limits

- The local encrypted v1 endpoint, identity, single-use ticket, approval challenge and nonce check remain in use.
- Android requests X-UR-Input live1. The host advertises live1 in the approved capability list. Browser clients request the ur.time1 WebSocket subprotocol for duration support. Zero seconds means until disconnect. These extensions do not grant access.
- Acknowledgments confirm input dispatch only. They do not verify insertion in the target application. The client retains up to 24 pending action identifiers. It does not retry input.
- The app checks the focused Windows control or macOS accessibility element. Some applications share one native control across many fields. Focus can also change during OS dispatch. Check the target before you type.
- The app accepts commits of up to 80 UTF-16 units. It rejects ambiguous batch deletions and corrections to existing text. Third-party keyboards control their own prediction and retention policies.
- The browser retains its existing text action. No clipboard data crosses the connection. The host does not discover or reconnect phones automatically.
- Test real keyboard composition, drag, focus changes, suspend, lock, reconnect, installation and upgrades on isolated devices before release. Verify macOS on a Mac.

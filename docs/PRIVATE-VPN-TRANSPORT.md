# Private VPN / Overlay Transport Foundation (Optional, Unverified)

## Purpose
This document defines the supported security model for optional college-to-home access over Wi-Fi using a user-owned, authenticated private VPN or overlay network.

## Supported Architecture (No Public Exposure)
- **Transport:** User-owned, authenticated private VPN/overlay (for example, your own WireGuard private subnet) using RFC 1918 private addresses only (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`).
- **Pairing & Trust:** Explicit fresh QR pairing, 6-digit approval on the unlocked desktop, and app-scoped pinned TLS (`SPKI` + cert SHA-256) remain mandatory.
- **No Automatic VPN Selection:** `Binding.Rank` excludes tunnel/VPN interfaces by default so LAN pairing never silently selects a virtual adapter.
- **Zero Forbidden Changes:**
  - No public IP listeners (`0.0.0.0` / `::` rejected).
  - No port forwarding, UPnP, NAT hole-punching, or public relay servers.
  - No paid APIs, provider accounts, or driver installs bundled with Universal Remote.
  - No silent changes to Windows power settings, firewall rules, lock screen, or unattended startup.

## Security Limits & Unverified Items
- **College-to-home VPN transport:** **Unverified** on physical hardware in `v0.9.4`. Validate your own VPN routing, MTU, firewall policy, and latency before relying on it.
- **Screen-off awake PC use:** `v0.9.5` provides an OFF-by-default, AC-only local opt-in (`PowerRequestSystemRequired` only, never `DISPLAY_REQUIRED`). It never alters Windows global power, lid, battery, or lock settings. Closed-lid operation requires the owner to set **Plugged in lid close action = Do nothing** manually in Windows Power Options, with adequate ventilation. If lid-close disables desktop capture, streaming stops cleanly with `capture-unavailable` and no stale frame. Control stops immediately on actual sleep, lock, AC removal, pause, revoke, or expiry.
- **Wi-Fi wake / Wake-on-LAN:** **Not implemented and unverified**. Do not expect a sleeping or powered-off PC to wake remotely.
- **Background persistence:** Universal Remote does not run a hidden background service or store unattended credentials. Each session remains strictly owner-approved and in-memory.
